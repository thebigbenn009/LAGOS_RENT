package com.lagosrent.rental.infrastructure.client;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.lagosrent.rental.application.exception.DownstreamServiceUnavailableException;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.*;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static java.util.UUID.fromString;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@WireMockTest
@DisplayName("ListingClient Resilience: Timeouts, Circuit Breaker, and Bulkhead")
public class ListingClientResilienceTest {
    private final UUID listingId = fromString("fa3f3a60-5a84-4514-8731-12db97eff937");

    @Test
    @DisplayName("Socket read timeout aborts hung listing-service call and throws DownstreamServiceUnavailableException")
    void readTimeoutFailsFast(WireMockRuntimeInfo wm) {
        stubFor(get(urlEqualTo("/api/v1/listings/" + listingId))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withFixedDelay(600)
                )
        );

        ListingClient client = buildClient(wm.getHttpBaseUrl(), 150, 150, 10, 25);

        long startNanos = System.nanoTime();
        assertThatThrownBy(() -> client.getListing(listingId))
                .isInstanceOf(DownstreamServiceUnavailableException.class)
                .hasMessageContaining("Listing Service is currently unavailable");
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        assertThat(elapsedMs).isLessThan(500L);

    }

    @Test
    @DisplayName("Repeated 404 Not Found responses do NOT trip the circuit breaker")
    void client4xxDoesNotOpenCircuitBreaker(WireMockRuntimeInfo wm) {
        stubFor(get(urlEqualTo("/api/v1/listings/" + listingId))
                .willReturn(aResponse().withStatus(404)));

        CircuitBreakerRegistry cbRegistry = CircuitBreakerRegistry.of(
                CircuitBreakerConfig.custom()
                        .slidingWindowSize(4)
                        .minimumNumberOfCalls(4)
                        .failureRateThreshold(50.0f)
                        .ignoreExceptions(HttpClientErrorException.class)
                        .build()
        );

        ListingClient client = new ListingClient(
                RestClient.builder(),
                wm.getHttpBaseUrl(),
                500,
                500,
                cbRegistry,
                BulkheadRegistry.ofDefaults()
        );


        for (int i = 0; i < 6; i++) {
            assertThatThrownBy(() -> client.getListing(listingId))
                    .isInstanceOf(HttpClientErrorException.NotFound.class);
        }


        CircuitBreaker cb = cbRegistry.circuitBreaker("listingService");
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(cb.getMetrics().getNumberOfFailedCalls()).isZero();
    }

    @Test
    @DisplayName("Repeated 5xx failures trip circuit breaker OPEN and skip network on subsequent calls")
    void serverErrorsTripCircuitOpen(WireMockRuntimeInfo wm) {
        stubFor(get(urlEqualTo("/api/v1/listings/" + listingId))
                .willReturn(aResponse().withStatus(500)));

        CircuitBreakerRegistry cbRegistry = CircuitBreakerRegistry.of(
                CircuitBreakerConfig.custom()
                        .slidingWindowSize(4)
                        .minimumNumberOfCalls(4)
                        .failureRateThreshold(50.0f)
                        .waitDurationInOpenState(Duration.ofSeconds(30))
                        .ignoreExceptions(HttpClientErrorException.class)
                        .build()
        );

        ListingClient client = new ListingClient(
                RestClient.builder(),
                wm.getHttpBaseUrl(),
                500,
                500,
                cbRegistry,
                BulkheadRegistry.ofDefaults()
        );

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> client.getListing(listingId))
                    .isInstanceOf(DownstreamServiceUnavailableException.class);
        }

        assertThat(cbRegistry.circuitBreaker("listingService").getState())
                .isEqualTo(CircuitBreaker.State.OPEN);

        // 5th call must be rejected locally without hitting Wiremock
        assertThatThrownBy(() -> client.getListing(listingId))
                .isInstanceOf(DownstreamServiceUnavailableException.class)
                .hasCauseInstanceOf(CallNotPermittedException.class);

        verify(4, getRequestedFor(urlEqualTo("/api/v1/listings/" + listingId)));
    }

    @Test
    @DisplayName("Bulkhead rejects excess concurrent calls when maxConcurrentCalls is saturated")
    void bulkheadRejectsOverflow(WireMockRuntimeInfo wm) throws Exception {
        stubFor(get(urlEqualTo("/api/v1/listings/" + listingId))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withFixedDelay(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"" + listingId + "\",\"status\":\"PUBLISHED\"}")));

        BulkheadRegistry bhRegistry = BulkheadRegistry.of(
                BulkheadConfig.custom()
                        .maxConcurrentCalls(1)
                        .maxWaitDuration(Duration.ZERO)
                        .build()
        );

        ListingClient client = new ListingClient(
                RestClient.builder(),
                wm.getHttpBaseUrl(),
                1000,
                1000,
                CircuitBreakerRegistry.ofDefaults(),
                bhRegistry
        );

        CountDownLatch inFlight = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<?> firstCall = executor.submit(() -> {
                inFlight.countDown();
                return client.getListing(listingId);
            });

            assertThat(inFlight.await(1, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(75); // Ensure first thread has entered the bulkhead + Wiremock call

            assertThatThrownBy(() -> client.getListing(listingId))
                    .isInstanceOf(DownstreamServiceUnavailableException.class)
                    .hasCauseInstanceOf(BulkheadFullException.class);

            firstCall.get(2, TimeUnit.SECONDS);

        }

    }

    private ListingClient buildClient(String baseUrl, int connectMs, int readMs, int minCalls, int maxConcurrent) {
        CircuitBreakerRegistry cbRegistry = CircuitBreakerRegistry.of(
                CircuitBreakerConfig.custom()
                        .minimumNumberOfCalls(minCalls)
                        .ignoreExceptions(HttpClientErrorException.class)
                        .build()
        );
        BulkheadRegistry bhRegistry = BulkheadRegistry.of(
                BulkheadConfig.custom()
                        .maxConcurrentCalls(maxConcurrent)
                        .maxWaitDuration(Duration.ZERO)
                        .build()
        );
        return new ListingClient(RestClient.builder(), baseUrl, connectMs, readMs, cbRegistry, bhRegistry);
    }
}