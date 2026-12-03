package com.lagosrent.rental.infrastructure.client;

import com.lagosrent.rental.application.exception.DownstreamServiceUnavailableException;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Component
@Slf4j
public class ListingClient {

    private static final String DOWNSTREAM_SERVICE = "listing-service";
    private static final String RESILIENCE_INSTANCE = "listingService";

    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;
    private final Bulkhead bulkhead;

    public ListingClient(
            RestClient.Builder restClientBuilder,
            @Value("${listing-service.url:http://localhost:8082}") String listingServiceUrl,
            @Value("${listing-service.connect-timeout-ms:1500}") int connectTimeoutMs,
            @Value("${listing-service.read-timeout-ms:2500}") int readTimeoutMs,
            CircuitBreakerRegistry circuitBreakerRegistry,
            BulkheadRegistry bulkheadRegistry

    ) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(connectTimeoutMs));
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));

        this.restClient = restClientBuilder
                .requestFactory(requestFactory)
                .baseUrl(listingServiceUrl)
                .build();
        this.circuitBreaker = circuitBreakerRegistry.circuitBreaker(RESILIENCE_INSTANCE);
        this.bulkhead = bulkheadRegistry.bulkhead(RESILIENCE_INSTANCE);
    }

    /**
     * Fetches authoritative listing details from listing-service, guarded by
     * bulkhead isolation, a circuit breaker, and strict connect/read timeouts.
     */
    public ListingDetailDto getListing(UUID listingId) {
        try {
            return bulkhead.executeSupplier(() ->
                    circuitBreaker.executeSupplier(() -> fetchListing(listingId))
            );
        }
        catch (HttpClientErrorException ex) {
            throw ex;
        }
        catch (CallNotPermittedException ex) {
            log.warn("ListingService circuit breaker is OPEN; fast-failing lookup for listingId={}", listingId);
            throw new DownstreamServiceUnavailableException(
                    DOWNSTREAM_SERVICE,
                    "Listing Service is temporarily unavailable (circuit breaker open). Please try again shortly.",
                    ex
            );
        }
        catch (BulkheadFullException ex) {
            log.warn("ListingService bulkhead is FULL; rejecting lookup for listingId={}", listingId);
            throw new DownstreamServiceUnavailableException(
                    DOWNSTREAM_SERVICE,
                    "Listing Service is experiencing high load. Please try again shortly.",
                    ex
            );
        }
        catch (RestClientException ex) {
            log.error(
                    "ListingService HTTP call failed for listingId={}: {}: {}",
                    listingId, ex.getClass().getName(), ex.getMessage(), ex
            );
            throw new DownstreamServiceUnavailableException(
                    DOWNSTREAM_SERVICE,
                    "Listing Service is currently unavailable: " + ex.getMessage(),
                    ex
            );
        }
    }

    private ListingDetailDto fetchListing(UUID listingId) {
        ListingDetailDto detail = restClient.get()
                .uri("/api/v1/listings/{listingId}", listingId)
                .retrieve()
                .body(ListingDetailDto.class);

        if (detail == null || detail.id == null) {
            throw new IllegalStateException("Listing Service returned an empty payload for listingId=" + listingId);
        }
        return detail;
    }


    public record ListingDetailDto(
            UUID id,
            String landlordKeycloakId,
            String title,
            String status,
            BigDecimal rentAmount,
            String rentPeriod,
            BigDecimal moveInTotal,
            Long version,
            List<ListingFeeDto> fees
    ) {}

    public record ListingFeeDto(
            String feeType,
            BigDecimal amount,
            String recipient,
            String frequency,
            Boolean isRefundable,
            String explanation
    ) {}
}
