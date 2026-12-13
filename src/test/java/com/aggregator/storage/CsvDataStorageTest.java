package com.aggregator.storage;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.model.WriteMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.dataformat.csv.CsvMapper;
import tools.jackson.dataformat.csv.CsvReadFeature;

import java.nio.channels.ClosedByInterruptException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CsvDataStorageTest {

    @TempDir
    Path tempDir;

    private final CsvMapper mapper = CsvMapper.builder()
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(CsvReadFeature.EMPTY_STRING_AS_NULL)
            .build();
    private final StorageLockManager lockManager = new StorageLockManager();
    private final CsvDataStorage storage = new CsvDataStorage(mapper, lockManager);

    @Test
    void overwriteAppendTagEscapingAndNullFieldsRoundTripCorrectly() throws Exception {
        Path file = tempDir.resolve("result.csv");
        UnifiedRecord first = new UnifiedRecord(
                "open-meteo", "id-1", "Weather, Moscow", "weather", "humidity; wind",
                4.4, "°C", "https://example.com/1",
                Instant.parse("2026-12-13T10:00:00Z"),
                Instant.parse("2026-12-13T10:01:00Z"),
                List.of("a;b", "c\\d", "simple"));
        UnifiedRecord second = new UnifiedRecord(
                "hacker-news", "id-2", null, "story", null,
                null, null, "https://example.com/2",
                null,
                Instant.parse("2026-12-13T10:02:00Z"),
                List.of());

        storage.save(file, List.of(first), WriteMode.OVERWRITE);
        storage.save(file, List.of(second), WriteMode.APPEND);

        assertThat(storage.getFormat()).isEqualTo(StorageFormat.CSV);
        List<String> lines = Files.readAllLines(file);
        assertThat(lines).hasSize(3);
        assertThat(lines.getFirst()).isEqualTo(CsvDataStorage.EXPECTED_HEADER);

        List<UnifiedRecord> read = storage.readAll(file);
        assertThat(read).containsExactly(first, second);
    }

    @Test
    void appendAddsLeadingNewlineWhenExistingFileDoesNotEndWithNewline() throws Exception {
        Path file = tempDir.resolve("no-trailing-newline.csv");
        Files.writeString(file, CsvDataStorage.EXPECTED_HEADER);

        UnifiedRecord record = sampleRecord("usgs-earthquake", "eq-1");
        storage.save(file, List.of(record), WriteMode.APPEND);

        assertThat(storage.readAll(file)).containsExactly(record);
    }

    @Test
    void emptyOverwriteCreatesHeaderOnlyCsvAndSupportsSubsequentAppend() throws Exception {
        Path file = tempDir.resolve("session.csv");
        storage.save(file, List.of(sampleRecord("open-meteo", "stale")), WriteMode.OVERWRITE);

        storage.save(file, List.of(), WriteMode.OVERWRITE);
        assertThat(Files.readAllLines(file)).containsExactly(CsvDataStorage.EXPECTED_HEADER);
        assertThat(storage.readAll(file)).isEmpty();

        UnifiedRecord fresh = sampleRecord("open-meteo", "fresh-1");
        storage.save(file, List.of(fresh), WriteMode.APPEND);
        assertThat(Files.readAllLines(file)).hasSize(2);
        assertThat(storage.readAll(file)).containsExactly(fresh);
    }

    @Test
    void invalidHeaderMissingColumnsOrMissingFileThrowExpectedExceptions() throws Exception {
        Path missing = tempDir.resolve("missing.csv");
        assertThatThrownBy(() -> storage.readAll(missing)).isInstanceOf(NoSuchFileException.class);

        Path badHeader = tempDir.resolve("bad-header.csv");
        Files.writeString(badHeader, "wrong,header\n1,2\n");
        assertThatThrownBy(() -> storage.readAll(badHeader))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("Unexpected CSV header");

        Path missingRequired = tempDir.resolve("missing-required.csv");
        Files.writeString(missingRequired, CsvDataStorage.EXPECTED_HEADER + "\n,id-only,,,,,,,,,\n");
        assertThatThrownBy(() -> storage.readAll(missingRequired))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("missing required column");
    }

    @Test
    void concurrentWritersAndReadersMaintainConsistencyWithoutLostUpdatesOrErrors() throws Exception {
        Path file = tempDir.resolve("concurrent.csv");
        storage.save(file, List.of(), WriteMode.OVERWRITE);

        int writerCount = 6;
        int recordsPerWriter = 20;
        int readerCount = 4;

        CountDownLatch ready = new CountDownLatch(writerCount + readerCount);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch writersDone = new CountDownLatch(writerCount);

        try (ExecutorService pool = Executors.newFixedThreadPool(writerCount + readerCount)) {
            List<Future<Void>> futures = new ArrayList<>();

            for (int w = 0; w < writerCount; w++) {
                final int writerId = w;
                futures.add(pool.submit((Callable<Void>) () -> {
                    ready.countDown();
                    assertThat(startGate.await(5, TimeUnit.SECONDS)).isTrue();
                    try {
                        for (int i = 0; i < recordsPerWriter; i++) {
                            UnifiedRecord record = sampleRecord("source-" + writerId, "w" + writerId + "-r" + i);
                            storage.save(file, List.of(record), WriteMode.APPEND);
                        }
                    } finally {
                        writersDone.countDown();
                    }
                    return null;
                }));
            }

            for (int r = 0; r < readerCount; r++) {
                futures.add(pool.submit((Callable<Void>) () -> {
                    ready.countDown();
                    assertThat(startGate.await(5, TimeUnit.SECONDS)).isTrue();
                    while (writersDone.getCount() > 0) {
                        List<UnifiedRecord> snapshot = storage.readAll(file);
                        assertThat(snapshot).isNotNull();
                    }
                    return null;
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            startGate.countDown();

            for (Future<Void> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        }

        List<UnifiedRecord> finalRecords = storage.readAll(file);
        assertThat(finalRecords).hasSize(writerCount * recordsPerWriter);
        assertThat(finalRecords.stream().map(UnifiedRecord::externalId).distinct().count())
                .isEqualTo(writerCount * recordsPerWriter);
    }

    @Test
    void interruptedAppendLeavesExistingCsvIntactAndCleansUpTempFiles() throws Exception {
        Path file = tempDir.resolve("atomic-append.csv");
        UnifiedRecord initial = sampleRecord("open-meteo", "initial-1");
        storage.save(file, List.of(initial), WriteMode.OVERWRITE);

        List<UnifiedRecord> largeBatch = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            largeBatch.add(sampleRecord("hacker-news", "batch-" + i));
        }

        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> storage.save(file, largeBatch, WriteMode.APPEND))
                    .isInstanceOf(ClosedByInterruptException.class);
        } finally {
            Thread.interrupted();
        }

        assertThat(storage.readAll(file)).containsExactly(initial);
        try (Stream<Path> files = Files.list(tempDir)) {
            assertThat(files).containsExactly(file);
        }
    }

    @Test
    void unifiedRecordAndCsvReadRejectBlankSourceOrExternalId() throws Exception {
        assertThatThrownBy(() -> sampleRecord("   ", "id-1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("source");
        assertThatThrownBy(() -> sampleRecord("open-meteo", "   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("externalId");

        Path blankIdFile = tempDir.resolve("blank-id.csv");
        Files.writeString(blankIdFile, CsvDataStorage.EXPECTED_HEADER + "\nopen-meteo,\"   \",Title,,,,,,,,\n");
        assertThatThrownBy(() -> storage.readAll(blankIdFile))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("missing required column");
    }

    private static UnifiedRecord sampleRecord(String source, String externalId) {
        return new UnifiedRecord(
                source,
                externalId,
                "Title " + externalId,
                "category",
                "summary",
                9.5,
                "unit",
                "https://example.com/" + externalId,
                Instant.parse("2026-12-13T10:00:00Z"),
                Instant.parse("2026-12-13T10:01:00Z"),
                List.of("t1", "t2"));
    }
}
