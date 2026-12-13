package com.aggregator.web.dto;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.polling.PollingDataResult;

import java.util.List;

public record DataResponse(
        String sourceFilter,
        StorageFormat format,
        String outputPath,
        int count,
        List<UnifiedRecord> records) {

    public static DataResponse from(PollingDataResult result) {
        return new DataResponse(
                result.sourceFilter(),
                result.format(),
                result.outputPath(),
                result.records().size(),
                result.records());
    }
}
