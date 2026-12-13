package com.aggregator.web.dto;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.WriteMode;
import com.aggregator.polling.PollingStatusSnapshot;

import java.util.List;
import java.util.Map;

public record PollingStatusResponse(
        boolean running,
        int n,
        int t,
        StorageFormat format,
        WriteMode mode,
        String outputPath,
        int limit,
        Map<String, List<Map<String, String>>> activeSources,
        int activeTasksCount) {

    public static PollingStatusResponse from(PollingStatusSnapshot snapshot) {
        return new PollingStatusResponse(
                snapshot.running(),
                snapshot.n(),
                snapshot.t(),
                snapshot.format(),
                snapshot.mode(),
                snapshot.outputPath(),
                snapshot.limit(),
                snapshot.activeSources(),
                snapshot.activeTasksCount());
    }
}
