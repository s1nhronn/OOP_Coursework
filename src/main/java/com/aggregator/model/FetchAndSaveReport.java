package com.aggregator.model;

import java.nio.file.Path;

public record FetchAndSaveReport(
        AggregationResult aggregationResult,
        Path outputPath,
        StorageFormat format,
        WriteMode writeMode,
        int savedCount,
        boolean saved) {
}
