package com.aggregator.polling;

import com.aggregator.model.PollTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Objects;

@Component
public final class PollingAuditLogger {

    public static final String AUDIT_LOGGER_NAME = "com.aggregator.polling.audit";

    private final Logger auditLogger;

    public PollingAuditLogger() {
        this(LoggerFactory.getLogger(AUDIT_LOGGER_NAME));
    }

    PollingAuditLogger(Logger auditLogger) {
        this.auditLogger = Objects.requireNonNull(auditLogger, "auditLogger must not be null");
    }

    public void logStart(PollTask task) {
        Objects.requireNonNull(task, "task must not be null");
        auditLogger.info("[START] {} {}", task.sourceName(), task.formattedParams());
    }

    public void logEnd(PollTask task, String result) {
        Objects.requireNonNull(task, "task must not be null");
        String normalizedResult = (result == null || result.isBlank()) ? "ERROR(Unknown)" : result;
        auditLogger.info("[END] {} {} {}", task.sourceName(), task.formattedParams(), normalizedResult);
    }
}
