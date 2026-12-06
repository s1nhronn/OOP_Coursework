package com.aggregator.aggregator;

import com.aggregator.model.AggregationResult;
import com.aggregator.model.FetchAndSaveReport;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.SourceInfo;
import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.model.WriteMode;
import com.aggregator.storage.DataStorage;
import com.aggregator.storage.StorageException;
import com.aggregator.storage.StorageRegistry;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class DataPipelineService {

    private final AggregatorService aggregatorService;
    private final StorageRegistry storageRegistry;
    private final SourceRegistry sourceRegistry;

    public DataPipelineService(AggregatorService aggregatorService, StorageRegistry storageRegistry,
            SourceRegistry sourceRegistry) {
        this.aggregatorService = Objects.requireNonNull(aggregatorService, "aggregatorService must not be null");
        this.storageRegistry = Objects.requireNonNull(storageRegistry, "storageRegistry must not be null");
        this.sourceRegistry = Objects.requireNonNull(sourceRegistry, "sourceRegistry must not be null");
    }

    public FetchAndSaveReport fetchAndSave(Collection<String> sourceNames, boolean fetchAll,
            Optional<StorageFormat> format, WriteMode mode,
            Path outputPath, FetchOptions options) throws IOException, StorageException, InterruptedException {
        StorageFormat resolvedFormat = storageRegistry.resolveFormat(format, outputPath);
        DataStorage storage = storageRegistry.get(resolvedFormat);

        AggregationResult result = aggregatorService.aggregate(sourceNames, fetchAll, options);

        if (!result.hasSuccesses()) {
            return new FetchAndSaveReport(result, outputPath, resolvedFormat, mode, 0, false);
        }
        storage.save(outputPath, result.records(), mode);
        return new FetchAndSaveReport(result, outputPath, resolvedFormat, mode, result.records().size(), true);
    }

    public List<UnifiedRecord> readRecords(Path inputPath, Optional<StorageFormat> format,
            Optional<String> sourceFilter) throws IOException, StorageException {
        StorageFormat resolvedFormat = storageRegistry.resolveFormat(format, inputPath);
        DataStorage storage = storageRegistry.get(resolvedFormat);
        if (sourceFilter.isPresent()) {
            return storage.readBySource(inputPath, sourceFilter.get().strip());
        }
        return storage.readAll(inputPath);
    }

    public List<SourceInfo> listSources() {
        return sourceRegistry.listSources();
    }
}
