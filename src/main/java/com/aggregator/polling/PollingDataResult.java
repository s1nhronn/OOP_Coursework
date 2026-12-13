package com.aggregator.polling;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;

import java.util.List;
import java.util.Objects;

public record PollingDataResult(
        String sourceFilter,
        StorageFormat format,
        String outputPath,
        List<UnifiedRecord> records) {

    public PollingDataResult {
        Objects.requireNonNull(format, "format must not be null");
        Objects.requireNonNull(outputPath, "outputPath must not be null");
        records = records == null ? List.of() : List.copyOf(records);
    }
}
