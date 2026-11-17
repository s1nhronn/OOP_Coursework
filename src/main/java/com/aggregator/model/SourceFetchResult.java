package com.aggregator.model;

import java.util.List;

public sealed interface SourceFetchResult permits SourceFetchResult.Success, SourceFetchResult.Failure {

    String sourceName();

    long durationMs();

    record Success(String sourceName, List<UnifiedRecord> records, long durationMs)
            implements SourceFetchResult {
        public Success {
            records = List.copyOf(records);
        }
    }

    record Failure(String sourceName, String errorMessage, long durationMs)
            implements SourceFetchResult {
    }
}
