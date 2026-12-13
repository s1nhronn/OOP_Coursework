package com.aggregator.storage;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.model.WriteMode;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.MappingIterator;
import tools.jackson.dataformat.csv.CsvMapper;
import tools.jackson.dataformat.csv.CsvReadFeature;
import tools.jackson.dataformat.csv.CsvSchema;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.OutputStream;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.Lock;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

@Component
public final class CsvDataStorage implements DataStorage {

    static final CsvSchema SCHEMA = CsvSchema.builder()
            .addColumn("source")
            .addColumn("externalId")
            .addColumn("title")
            .addColumn("category")
            .addColumn("summary")
            .addNumberColumn("metricValue")
            .addColumn("metricUnit")
            .addColumn("url")
            .addColumn("eventTime")
            .addColumn("fetchedAt")
            .addColumn("tags")
            .build();

    static final String EXPECTED_HEADER = StreamSupport.stream(SCHEMA.spliterator(), false)
            .map(CsvSchema.Column::getName)
            .collect(Collectors.joining(","));

    private final CsvMapper mapper;
    private final StorageLockManager lockManager;

    public CsvDataStorage(CsvMapper mapper, StorageLockManager lockManager) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.lockManager = Objects.requireNonNull(lockManager, "lockManager must not be null");
    }

    @Override
    public StorageFormat getFormat() {
        return StorageFormat.CSV;
    }

    @Override
    public void save(Path path, List<UnifiedRecord> records, WriteMode mode) throws IOException, StorageException {
        Objects.requireNonNull(path, "path must not be null");
        Objects.requireNonNull(records, "records must not be null");
        Objects.requireNonNull(mode, "mode must not be null");

        Lock writeLock = lockManager.writeLock(path);
        writeLock.lock();
        try {
            boolean appendToExisting = mode == WriteMode.APPEND && StorageFiles.hasContent(path);
            if (!appendToExisting) {
                List<CsvRow> rows = records.stream().map(CsvRow::from).toList();
                StorageFiles.writeAtomically(path, tempFile -> writeFreshCsv(tempFile, path, rows));
                return;
            }

            verifyHeader(path);
            if (records.isEmpty()) {
                return;
            }

            List<CsvRow> rows = records.stream().map(CsvRow::from).toList();
            String serializedRows = serializeRowsWithoutHeader(path, rows);
            boolean addLeadingNewline = !endsWithNewline(path);

            StorageFiles.writeAtomically(
                    path, tempFile -> appendAtomically(path, tempFile, addLeadingNewline, serializedRows));
        } finally {
            writeLock.unlock();
        }
    }

    @Override
    public List<UnifiedRecord> readAll(Path path) throws IOException, StorageException {
        Objects.requireNonNull(path, "path must not be null");
        Lock readLock = lockManager.readLock(path);
        readLock.lock();
        try {
            StorageFiles.requireReadableFile(path);
            if (!StorageFiles.hasContent(path)) {
                return List.of();
            }
            verifyHeader(path);
            try (MappingIterator<CsvRow> iterator = mapper.readerFor(CsvRow.class)
                    .with(SCHEMA.withHeader())
                    .with(CsvReadFeature.EMPTY_STRING_AS_NULL)
                    .readValues(path.toFile())) {
                List<CsvRow> rows = iterator.readAll();
                List<UnifiedRecord> records = new ArrayList<>(rows.size());
                for (CsvRow row : rows) {
                    records.add(row.toRecord(path));
                }
                return List.copyOf(records);
            } catch (JacksonException e) {
                throw new StorageException("Failed to read CSV file " + path + ": " + e.getOriginalMessage(), e);
            }
        } finally {
            readLock.unlock();
        }
    }

    private void writeFreshCsv(Path tempFile, Path targetPath, List<CsvRow> rows)
            throws IOException, StorageException {
        try (Writer writer = Files.newBufferedWriter(
                tempFile, StandardCharsets.UTF_8, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            if (rows.isEmpty()) {
                writer.write(EXPECTED_HEADER);
                writer.write('\n');
                return;
            }
            mapper.writer(SCHEMA.withHeader()).writeValue(writer, rows);
        } catch (JacksonException e) {
            throw new StorageException("Failed to write CSV file " + targetPath + ": " + e.getOriginalMessage(), e);
        }
    }

    private String serializeRowsWithoutHeader(Path targetPath, List<CsvRow> rows)
            throws IOException, StorageException {
        try (StringWriter buffer = new StringWriter()) {
            mapper.writer(SCHEMA.withoutHeader()).writeValue(buffer, rows);
            return buffer.toString();
        } catch (JacksonException e) {
            throw new StorageException("Failed to serialize CSV rows for " + targetPath + ": " + e.getOriginalMessage(),
                    e);
        }
    }

    private static void appendAtomically(
            Path existingFile,
            Path tempFile,
            boolean addLeadingNewline,
            String serializedRows) throws IOException {
        try (OutputStream out = Files.newOutputStream(
                tempFile, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            Files.copy(existingFile, out);
            if (addLeadingNewline) {
                out.write('\n');
            }
            out.write(serializedRows.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void verifyHeader(Path path) throws IOException, StorageException {
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String header = reader.readLine();
            if (header == null || !header.strip().equals(EXPECTED_HEADER)) {
                throw new StorageException("Unexpected CSV header in " + path
                        + ". Expected: " + EXPECTED_HEADER + ", but was: " + header);
            }
        }
    }

    private static boolean endsWithNewline(Path path) throws IOException {
        try (SeekableByteChannel channel = Files.newByteChannel(path, StandardOpenOption.READ)) {
            long size = channel.size();
            if (size == 0) {
                return true;
            }
            channel.position(size - 1);
            ByteBuffer buffer = ByteBuffer.allocate(1);
            channel.read(buffer);
            byte last = buffer.get(0);
            return last == '\n' || last == '\r';
        }
    }

    static String encodeTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < tags.size(); i++) {
            if (i > 0) {
                sb.append(';');
            }
            String tag = tags.get(i);
            for (int j = 0; j < tag.length(); j++) {
                char c = tag.charAt(j);
                if (c == '\\' || c == ';') {
                    sb.append('\\');
                }
                sb.append(c);
            }
        }
        return sb.toString();
    }

    static List<String> decodeTags(String raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> tags = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean escaped = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (escaped) {
                current.append(c);
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else if (c == ';') {
                tags.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (escaped) {
            current.append('\\');
        }
        tags.add(current.toString());
        return List.copyOf(tags);
    }

    record CsvRow(
            String source,
            String externalId,
            String title,
            String category,
            String summary,
            Double metricValue,
            String metricUnit,
            String url,
            Instant eventTime,
            Instant fetchedAt,
            String tags) {
        static CsvRow from(UnifiedRecord record) {
            return new CsvRow(
                    record.source(),
                    record.externalId(),
                    record.title(),
                    record.category(),
                    record.summary(),
                    record.metricValue(),
                    record.metricUnit(),
                    record.url(),
                    record.eventTime(),
                    record.fetchedAt(),
                    encodeTags(record.tags()));
        }

        UnifiedRecord toRecord(Path path) throws StorageException {
            if (source == null || source.isBlank() || externalId == null || externalId.isBlank()) {
                throw new StorageException(
                        "Cannot read CSV file " + path + ": missing required column 'source' or 'externalId'");
            }
            return new UnifiedRecord(
                    source,
                    externalId,
                    title,
                    category,
                    summary,
                    metricValue,
                    metricUnit,
                    url,
                    eventTime,
                    fetchedAt,
                    decodeTags(tags));
        }
    }
}
