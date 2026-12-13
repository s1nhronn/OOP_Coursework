package com.aggregator.polling;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.WriteMode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record PollingStatusSnapshot(
        boolean running,
        int n,
        int t,
        StorageFormat format,
        WriteMode mode,
        String outputPath,
        int limit,
        Map<String, List<Map<String, String>>> activeSources,
        int activeTasksCount) {

    public PollingStatusSnapshot {
        Objects.requireNonNull(format, "format must not be null");
        Objects.requireNonNull(mode, "mode must not be null");
        Objects.requireNonNull(outputPath, "outputPath must not be null");
        activeSources = activeSources == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(activeSources));
    }

    public static PollingStatusSnapshot running(PollingSessionConfig config) {
        return new PollingStatusSnapshot(
                true,
                config.n(),
                config.t(),
                config.format(),
                config.mode(),
                config.outputPath().toString(),
                config.limit(),
                config.activeSources(),
                config.tasks().size());
    }

    public static PollingStatusSnapshot stopped(
            int n, int t, StorageFormat format, WriteMode mode, String outputPath, int limit) {
        return new PollingStatusSnapshot(false, n, t, format, mode, outputPath, limit, Map.of(), 0);
    }
}
