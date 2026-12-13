package com.aggregator.config;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.WriteMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@ConfigurationProperties(prefix = "aggregator")
public record AggregatorProperties(
        HttpProperties http,
        PollingProperties polling,
        StorageProperties storage,
        LoggingProperties logging,
        Map<String, SourceProperties> sources) {

    public AggregatorProperties {
        Objects.requireNonNull(http, "aggregator.http must not be null");
        Objects.requireNonNull(polling, "aggregator.polling must not be null");
        Objects.requireNonNull(storage, "aggregator.storage must not be null");
        Objects.requireNonNull(logging, "aggregator.logging must not be null");
        sources = sources == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(sources));
    }

    public record HttpProperties(
            Duration connectTimeout,
            Duration requestTimeout,
            String userAgent) {

        public HttpProperties {
            Objects.requireNonNull(connectTimeout, "connectTimeout must not be null");
            Objects.requireNonNull(requestTimeout, "requestTimeout must not be null");
            if (userAgent == null || userAgent.isBlank()) {
                throw new IllegalArgumentException("userAgent must not be blank");
            }
        }
    }

    public record PollingProperties(
            int n,
            int t,
            int maxConcurrency,
            int limit,
            Duration shutdownAwaitTimeout) {

        public PollingProperties {
            if (maxConcurrency < 1) {
                throw new IllegalArgumentException("maxConcurrency must be >= 1");
            }
            if (n < 1 || n > maxConcurrency) {
                throw new IllegalArgumentException("n must be between 1 and " + maxConcurrency);
            }
            if (t < 1) {
                throw new IllegalArgumentException("t must be >= 1");
            }
            if (limit < 1 || limit > 100) {
                throw new IllegalArgumentException("limit must be between 1 and 100");
            }
            Objects.requireNonNull(shutdownAwaitTimeout, "shutdownAwaitTimeout must not be null");
            if (shutdownAwaitTimeout.isNegative() || shutdownAwaitTimeout.isZero()) {
                throw new IllegalArgumentException("shutdownAwaitTimeout must be positive");
            }
        }
    }

    public record StorageProperties(
            StorageFormat format,
            WriteMode mode,
            Path outputPath) {

        public StorageProperties {
            Objects.requireNonNull(format, "format must not be null");
            Objects.requireNonNull(mode, "mode must not be null");
            Objects.requireNonNull(outputPath, "outputPath must not be null");
        }
    }

    public record LoggingProperties(String pollLogFile) {

        public LoggingProperties {
            if (pollLogFile == null || pollLogFile.isBlank()) {
                throw new IllegalArgumentException("pollLogFile must not be blank");
            }
        }
    }

    public record SourceProperties(
            String baseUrl,
            List<Map<String, String>> defaultParams) {

        public SourceProperties {
            if (baseUrl == null || baseUrl.isBlank()) {
                throw new IllegalArgumentException("baseUrl must not be blank");
            }
            if (defaultParams == null) {
                defaultParams = List.of();
            } else {
                defaultParams = defaultParams.stream()
                        .map(params -> params == null
                                ? Map.<String, String>of()
                                : Collections.unmodifiableMap(new LinkedHashMap<>(params)))
                        .toList();
            }
        }
    }
}
