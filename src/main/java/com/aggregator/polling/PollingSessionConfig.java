package com.aggregator.polling;

import com.aggregator.model.PollTask;
import com.aggregator.model.StorageFormat;
import com.aggregator.model.WriteMode;
import com.aggregator.storage.StorageTarget;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record PollingSessionConfig(
        int n,
        int t,
        StorageFormat format,
        WriteMode mode,
        Path outputPath,
        int limit,
        Map<String, List<Map<String, String>>> activeSources,
        List<PollTask> tasks) {

    public PollingSessionConfig {
        Objects.requireNonNull(format, "format must not be null");
        Objects.requireNonNull(mode, "mode must not be null");
        Objects.requireNonNull(outputPath, "outputPath must not be null");
        Objects.requireNonNull(activeSources, "activeSources must not be null");
        Objects.requireNonNull(tasks, "tasks must not be null");

        Map<String, List<Map<String, String>>> copiedSources = new LinkedHashMap<>();
        activeSources.forEach((source, paramList) -> copiedSources.put(
                source,
                paramList.stream()
                        .map(params -> Collections.unmodifiableMap(new LinkedHashMap<>(params)))
                        .toList()));
        activeSources = Collections.unmodifiableMap(copiedSources);
        tasks = List.copyOf(tasks);
    }

    public StorageTarget storageTarget() {
        return new StorageTarget(outputPath, format);
    }
}
