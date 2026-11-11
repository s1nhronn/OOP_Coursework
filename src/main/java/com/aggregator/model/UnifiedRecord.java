package com.aggregator.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record UnifiedRecord(
        String source,
        String externalId,
        String title,
        String category,
        String summary,
        Double metricValue,
        String metricUnit,
        String url,
        Instant eventTime,
        Instant fetchedAt,
        List<String> tags) {
    public UnifiedRecord {
        Objects.requireNonNull(source, "source must not be null");
        Objects.requireNonNull(externalId, "externalId must not be null");

        tags = tags == null
                ? List.of()
                : tags.stream()
                        .filter(Objects::nonNull)
                        .filter(tag -> !tag.isBlank())
                        .toList();
    }
}
