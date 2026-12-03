package com.lagosrent.rental.application.exception;

import lombok.Getter;

/**
 * Thrown when a required downstream dependency fails, times out,
 * has an open circuit breaker, or rejects calls due to bulkhead saturation.
 */
@Getter
public class DownstreamServiceUnavailableException extends RuntimeException {
    private final String serviceName;

    public DownstreamServiceUnavailableException(String serviceName, String message) {
        super(message);
        this.serviceName = serviceName;
    }

    public DownstreamServiceUnavailableException(String serviceName, String message, Throwable cause) {
        super(message, cause);
        this.serviceName = serviceName;
    }

    public String getServiceName() {
        return serviceName;
    }
}
