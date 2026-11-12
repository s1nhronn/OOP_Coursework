package com.aggregator.http;

import java.time.Duration;
import java.util.Objects;

public record HttpClientConfig(Duration connectTimeout, Duration requestTimeout, String userAgent) {

    public HttpClientConfig {
        Objects.requireNonNull(connectTimeout, "connectTimeout must not be null");
        Objects.requireNonNull(requestTimeout, "requestTimeout must not be null");
        Objects.requireNonNull(userAgent, "userAgent must not be null");
        if (connectTimeout.isNegative() || connectTimeout.isZero()
                || requestTimeout.isNegative() || requestTimeout.isZero()) {
            throw new IllegalArgumentException("timeouts must be positive");
        }
    }
}
