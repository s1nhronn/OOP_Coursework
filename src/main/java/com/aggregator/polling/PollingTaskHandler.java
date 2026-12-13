package com.aggregator.polling;

import com.aggregator.aggregator.AggregatorService;
import com.aggregator.model.PollTask;
import com.aggregator.model.SourceFetchResult;
import com.aggregator.storage.DataStorageService;
import com.aggregator.storage.StorageException;
import com.aggregator.storage.StorageTarget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

import java.io.IOException;
import java.util.Objects;

@Component
public final class PollingTaskHandler {

    private static final Logger log = LoggerFactory.getLogger(PollingTaskHandler.class);

    private final AggregatorService aggregatorService;
    private final DataStorageService dataStorageService;
    private final PollingAuditLogger auditLogger;

    public PollingTaskHandler(
            AggregatorService aggregatorService,
            DataStorageService dataStorageService,
            PollingAuditLogger auditLogger) {
        this.aggregatorService = Objects.requireNonNull(aggregatorService, "aggregatorService must not be null");
        this.dataStorageService = Objects.requireNonNull(dataStorageService, "dataStorageService must not be null");
        this.auditLogger = Objects.requireNonNull(auditLogger, "auditLogger must not be null");
    }

    public PollTaskExecutor forTarget(StorageTarget target) {
        Objects.requireNonNull(target, "target must not be null");
        return task -> execute(task, target);
    }

    public void execute(PollTask task, StorageTarget target) {
        Objects.requireNonNull(task, "task must not be null");
        Objects.requireNonNull(target, "target must not be null");

        auditLogger.logStart(task);
        String outcome = "ERROR(Unexpected)";
        try {
            SourceFetchResult result = aggregatorService.fetch(task);
            switch (result) {
                case SourceFetchResult.Success success -> {
                    if (Thread.currentThread().isInterrupted()) {
                        outcome = "INTERRUPTED";
                    } else {
                        if (!success.records().isEmpty()) {
                            dataStorageService.appendRecords(target, success.records());
                        }
                        outcome = "OK";
                    }
                }
                case SourceFetchResult.Failure failure -> outcome = failure.auditResult();
            }
        } catch (StorageException | IOException | JacksonException e) {
            log.warn("Failed to persist records for task {} ({}): {}",
                    task.sourceName(), task.formattedParams(), e.getMessage());
            outcome = "ERROR(" + e.getClass().getSimpleName() + ")";
        } catch (RuntimeException e) {
            log.warn("Unexpected runtime error during task {} ({}): {}",
                    task.sourceName(), task.formattedParams(), e.getMessage());
            outcome = "ERROR(" + e.getClass().getSimpleName() + ")";
        } finally {
            auditLogger.logEnd(task, outcome);
        }
    }
}
