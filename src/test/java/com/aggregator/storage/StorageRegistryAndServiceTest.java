package com.aggregator.storage;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.model.WriteMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.csv.CsvMapper;
import tools.jackson.dataformat.csv.CsvReadFeature;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StorageRegistryAndServiceTest {

    @TempDir
    Path tempDir;

    private final StorageLockManager lockManager = new StorageLockManager();
    private final JsonDataStorage jsonStorage = new JsonDataStorage(JsonMapper.builder().build(), lockManager);
    private final CsvDataStorage csvStorage = new CsvDataStorage(
            CsvMapper.builder()
                    .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                    .enable(CsvReadFeature.EMPTY_STRING_AS_NULL)
                    .build(),
            lockManager);
    private final StorageRegistry registry = new StorageRegistry(List.of(jsonStorage, csvStorage));
    private final DataStorageService service = new DataStorageService(registry, lockManager);

    @Test
    void storageRegistryResolvesFormatsAndRejectsDuplicatesOrUnknown() throws Exception {
        assertThat(registry.get(StorageFormat.JSON)).isSameAs(jsonStorage);
        assertThat(registry.get(StorageFormat.CSV)).isSameAs(csvStorage);
        assertThat(registry.resolveFormat(Optional.empty(), Path.of("data/out.csv"))).isEqualTo(StorageFormat.CSV);
        assertThat(registry.resolveFormat(Optional.of(StorageFormat.JSON), Path.of("data/out.dat")))
                .isEqualTo(StorageFormat.JSON);

        assertThatThrownBy(() -> registry.resolveFormat(Optional.empty(), Path.of("data/out.txt")))
                .isInstanceOf(StorageException.class);
        assertThatThrownBy(() -> new StorageRegistry(List.of(jsonStorage, jsonStorage)))
                .isInstanceOf(IllegalArgumentException.class);

        StorageRegistry jsonOnly = new StorageRegistry(List.of(jsonStorage));
        assertThatThrownBy(() -> jsonOnly.get(StorageFormat.CSV)).isInstanceOf(StorageException.class);
    }

    @Test
    void readRecordsReturnsEmptyListWhenFileDoesNotExist() throws Exception {
        StorageTarget jsonTarget = new StorageTarget(tempDir.resolve("absent.json"), StorageFormat.JSON);
        StorageTarget csvTarget = new StorageTarget(tempDir.resolve("absent.csv"), StorageFormat.CSV);

        assertThat(service.readRecords(jsonTarget, Optional.empty())).isEmpty();
        assertThat(service.readRecords(csvTarget, Optional.of("open-meteo"))).isEmpty();
    }

    @Test
    void sessionOverwriteClearsPriorDataAndSubsequentAppendsAccumulateForJsonAndCsv() throws Exception {
        verifySessionOverwriteLifecycle(new StorageTarget(tempDir.resolve("session.json"), StorageFormat.JSON));
        verifySessionOverwriteLifecycle(new StorageTarget(tempDir.resolve("session.csv"), StorageFormat.CSV));
    }

    @Test
    void sessionAppendPreservesExistingRecords() throws Exception {
        StorageTarget target = new StorageTarget(tempDir.resolve("append.json"), StorageFormat.JSON);
        UnifiedRecord initial = record("open-meteo", "initial");
        UnifiedRecord added = record("hacker-news", "added");

        service.prepareForSession(target, WriteMode.OVERWRITE);
        service.appendRecords(target, List.of(initial));

        service.prepareForSession(target, WriteMode.APPEND);
        service.appendRecords(target, List.of(added));

        assertThat(service.readRecords(target, Optional.empty())).containsExactly(initial, added);
    }

    private void verifySessionOverwriteLifecycle(StorageTarget target) throws Exception {
        UnifiedRecord oldRecord = record("open-meteo", "old-1");
        service.prepareForSession(target, WriteMode.OVERWRITE);
        service.appendRecords(target, List.of(oldRecord));
        assertThat(service.readRecords(target, Optional.empty())).containsExactly(oldRecord);

        // New session with OVERWRITE must wipe stale records and produce a valid empty file ready for APPEND ticks
        service.prepareForSession(target, WriteMode.OVERWRITE);
        assertThat(service.readRecords(target, Optional.empty())).isEmpty();

        UnifiedRecord tick1 = record("open-meteo", "tick-1");
        UnifiedRecord tick2 = record("usgs-earthquake", "tick-2");
        service.appendRecords(target, List.of(tick1));
        service.appendRecords(target, List.of(tick2));
        service.appendRecords(target, List.of());

        assertThat(service.readRecords(target, Optional.empty())).containsExactly(tick1, tick2);
        assertThat(service.readRecords(target, Optional.of("usgs-earthquake"))).containsExactly(tick2);
    }

    private static UnifiedRecord record(String source, String id) {
        return new UnifiedRecord(
                source,
                id,
                "Title " + id,
                "cat",
                "sum",
                1.0,
                "u",
                "https://example.com/" + id,
                Instant.parse("2026-12-13T10:00:00Z"),
                Instant.parse("2026-12-13T10:01:00Z"),
                List.of("t1"));
    }
}
