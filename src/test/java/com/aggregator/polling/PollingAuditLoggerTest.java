package com.aggregator.polling;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.read.ListAppender;
import com.aggregator.aggregator.AggregatorService;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.PollTask;
import com.aggregator.model.SourceFetchResult;
import com.aggregator.model.SourceFetchResult.FailureKind;
import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.storage.DataStorageService;
import com.aggregator.storage.StorageException;
import com.aggregator.storage.StorageTarget;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PollingAuditLoggerTest {

    private Logger auditLogbackLogger;
    private List<Appender<ILoggingEvent>> detachedAppenders;
    private boolean previousAdditive;
    private ListAppender<ILoggingEvent> listAppender;
    private PollingAuditLogger auditLogger;
    private AggregatorService aggregatorService;
    private DataStorageService dataStorageService;
    private PollingTaskHandler handler;
    private StorageTarget target;
    private PollTask sampleTask;

    @BeforeEach
    void setUp() {
        auditLogbackLogger = (Logger) LoggerFactory.getLogger(PollingAuditLogger.AUDIT_LOGGER_NAME);
        detachedAppenders = new ArrayList<>();
        auditLogbackLogger.iteratorForAppenders().forEachRemaining(detachedAppenders::add);
        detachedAppenders.forEach(auditLogbackLogger::detachAppender);
        previousAdditive = auditLogbackLogger.isAdditive();
        auditLogbackLogger.setAdditive(false);

        listAppender = new ListAppender<>();
        listAppender.start();
        auditLogbackLogger.addAppender(listAppender);

        auditLogger = new PollingAuditLogger();
        aggregatorService = mock(AggregatorService.class);
        dataStorageService = mock(DataStorageService.class);
        handler = new PollingTaskHandler(aggregatorService, dataStorageService, auditLogger);
        target = new StorageTarget(Path.of("target/test-data/audit.json"), StorageFormat.JSON);

        Map<String, String> params = new LinkedHashMap<>();
        params.put("latitude", "55.7558");
        params.put("longitude", "37.6173");
        sampleTask = new PollTask("open-meteo", params, FetchOptions.defaults());
    }

    @AfterEach
    void tearDown() {
        auditLogbackLogger.detachAppender(listAppender);
        listAppender.stop();
        detachedAppenders.forEach(auditLogbackLogger::addAppender);
        auditLogbackLogger.setAdditive(previousAdditive);
        Thread.interrupted();
    }

    @Test
    void logsStartAndOkEndAndAppendsRecordsOnSuccess() throws Exception {
        UnifiedRecord record = new UnifiedRecord(
                "open-meteo", "id-1", "Weather", "weather", "ok",
                5.0, "°C", "https://example.com", Instant.now(), Instant.now(), List.of());
        when(aggregatorService.fetch(sampleTask))
                .thenReturn(new SourceFetchResult.Success("open-meteo", List.of(record), 25));

        handler.forTarget(target).execute(sampleTask);

        verify(dataStorageService).appendRecords(target, List.of(record));
        assertThat(loggedMessages()).containsExactly(
                "[START] open-meteo latitude=55.7558,longitude=37.6173",
                "[END] open-meteo latitude=55.7558,longitude=37.6173 OK");
    }

    @Test
    void doesNotAppendRecordsAndLogsExactFailureOutcome() {
        when(aggregatorService.fetch(sampleTask))
                .thenReturn(new SourceFetchResult.Failure("open-meteo", FailureKind.TIMEOUT, null, "timed out", 1000))
                .thenReturn(new SourceFetchResult.Failure("open-meteo", FailureKind.HTTP_ERROR, 503, "down", 50))
                .thenReturn(new SourceFetchResult.Failure("open-meteo", FailureKind.PARSE_ERROR, null, "bad json", 10))
                .thenReturn(new SourceFetchResult.Failure("open-meteo", FailureKind.INTERRUPTED, null, "stop", 5));

        PollTaskExecutor executor = handler.forTarget(target);
        executor.execute(sampleTask);
        executor.execute(sampleTask);
        executor.execute(sampleTask);
        executor.execute(sampleTask);

        verifyNoInteractions(dataStorageService);
        assertThat(loggedMessages()).containsExactly(
                "[START] open-meteo latitude=55.7558,longitude=37.6173",
                "[END] open-meteo latitude=55.7558,longitude=37.6173 TIMEOUT",
                "[START] open-meteo latitude=55.7558,longitude=37.6173",
                "[END] open-meteo latitude=55.7558,longitude=37.6173 ERROR(HTTP_503)",
                "[START] open-meteo latitude=55.7558,longitude=37.6173",
                "[END] open-meteo latitude=55.7558,longitude=37.6173 ERROR(SourceParseException)",
                "[START] open-meteo latitude=55.7558,longitude=37.6173",
                "[END] open-meteo latitude=55.7558,longitude=37.6173 INTERRUPTED");
    }

    @Test
    void logsErrorWhenAppendRecordsThrowsStorageOrIoException() throws Exception {
        UnifiedRecord record = new UnifiedRecord(
                "open-meteo", "id-1", "Weather", "weather", "ok",
                5.0, "°C", "https://example.com", Instant.now(), Instant.now(), List.of());
        when(aggregatorService.fetch(sampleTask))
                .thenReturn(new SourceFetchResult.Success("open-meteo", List.of(record), 20));
        doThrow(new StorageException("corrupted header"))
                .doThrow(new IOException("disk full"))
                .when(dataStorageService).appendRecords(target, List.of(record));

        PollTaskExecutor executor = handler.forTarget(target);
        executor.execute(sampleTask);
        executor.execute(sampleTask);

        assertThat(loggedMessages()).containsExactly(
                "[START] open-meteo latitude=55.7558,longitude=37.6173",
                "[END] open-meteo latitude=55.7558,longitude=37.6173 ERROR(StorageException)",
                "[START] open-meteo latitude=55.7558,longitude=37.6173",
                "[END] open-meteo latitude=55.7558,longitude=37.6173 ERROR(IOException)");
    }

    @Test
    void skipsAppendRecordsAndLogsInterruptedWhenThreadWasInterruptedBeforeSave() {
        UnifiedRecord record = new UnifiedRecord(
                "open-meteo", "id-1", "Weather", "weather", "ok",
                5.0, "°C", "https://example.com", Instant.now(), Instant.now(), List.of());
        when(aggregatorService.fetch(sampleTask)).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            return new SourceFetchResult.Success("open-meteo", List.of(record), 15);
        });

        try {
            handler.forTarget(target).execute(sampleTask);
        } finally {
            Thread.interrupted();
        }

        verifyNoInteractions(dataStorageService);
        assertThat(loggedMessages()).containsExactly(
                "[START] open-meteo latitude=55.7558,longitude=37.6173",
                "[END] open-meteo latitude=55.7558,longitude=37.6173 INTERRUPTED");
    }

    private List<String> loggedMessages() {
        return listAppender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }
}
