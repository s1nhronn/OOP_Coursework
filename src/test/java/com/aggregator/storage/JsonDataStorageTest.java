package com.aggregator.storage;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.model.WriteMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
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

class JsonDataStorageTest {

    @TempDir
    Path tempDir;

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final StorageLockManager lockManager = new StorageLockManager();
    private final JsonDataStorage storage = new JsonDataStorage(mapper, lockManager);

    @Test
    void overwriteAppendAndReadBySourceWorkCorrectly() throws Exception {
        Path file = tempDir.resolve("nested/result.json");
        UnifiedRecord first = sampleRecord("open-meteo", "id-1");
        UnifiedRecord second = sampleRecord("hacker-news", "id-2");

        storage.save(file, List.of(first), WriteMode.OVERWRITE);
        storage.save(file, List.of(second), WriteMode.APPEND);

        assertThat(storage.getFormat()).isEqualTo(StorageFormat.JSON);
        assertThat(storage.readAll(file)).containsExactly(first, second);
        assertThat(storage.readBySource(file, "OPEN-METEO")).containsExactly(first);
    }

    @Test
    void emptyOverwriteCreatesValidJsonArrayAndSupportsSubsequentAppend() throws Exception {
        Path file = tempDir.resolve("result.json");
        storage.save(file, List.of(sampleRecord("open-meteo", "stale")), WriteMode.OVERWRITE);

        storage.save(file, List.of(), WriteMode.OVERWRITE);
        assertThat(storage.readAll(file)).isEmpty();

        UnifiedRecord fresh = sampleRecord("usgs-earthquake", "fresh-1");
        storage.save(file, List.of(fresh), WriteMode.APPEND);
        assertThat(storage.readAll(file)).containsExactly(fresh);
    }

    @Test
    void corruptedJsonPropagatesJacksonExceptionAndMissingFileThrowsNoSuchFile() throws Exception {
        Path missing = tempDir.resolve("missing.json");
        assertThatThrownBy(() -> storage.readAll(missing)).isInstanceOf(NoSuchFileException.class);

        Path broken = tempDir.resolve("broken.json");
        Files.writeString(broken, "{not-valid-json");
        assertThatThrownBy(() -> storage.readAll(broken)).isInstanceOf(JacksonException.class);
    }

    @Test
    void atomicWriteCleansUpTempFileOnFailure() throws Exception {
        Path target = tempDir.resolve("atomic.json");
        Files.writeString(target, "[]");

        assertThatThrownBy(() -> StorageFiles.writeAtomically(target, tempFile -> {
            Files.writeString(tempFile, "partial");
            throw new IOException("simulated disk failure");
        })).isInstanceOf(IOException.class);

        assertThat(Files.readString(target)).isEqualTo("[]");
        try (Stream<Path> files = Files.list(tempDir)) {
            assertThat(files).containsExactly(target);
        }
    }

    @Test
    void concurrentWritersAndReadersMaintainConsistencyWithoutLostUpdatesOrErrors() throws Exception {
        Path file = tempDir.resolve("concurrent.json");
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

    private static UnifiedRecord sampleRecord(String source, String externalId) {
        return new UnifiedRecord(
                source,
                externalId,
                "Title " + externalId,
                "category",
                "summary",
                12.5,
                "unit",
                "https://example.com/" + externalId,
                Instant.parse("2026-12-13T10:00:00Z"),
                Instant.parse("2026-12-13T10:01:00Z"),
                List.of("tag1", "tag2"));
    }
}
