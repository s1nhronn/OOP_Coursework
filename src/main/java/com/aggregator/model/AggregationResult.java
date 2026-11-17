package com.aggregator.model;

import java.util.List;

public record AggregationResult(
        List<UnifiedRecord> records,
        List<SourceError> errors,
        List<String> succeededSources,
        long totalDurationMs) {
    public AggregationResult {
        records = List.copyOf(records);
        errors = List.copyOf(errors);
        succeededSources = List.copyOf(succeededSources);
    }

    public boolean hasSuccesses() {
        return !succeededSources.isEmpty();
    }

    public boolean hasErrors() {
        return !errors.isEmpty();
    }
}
