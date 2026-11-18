package com.aggregator.cli;

import com.aggregator.model.AggregationResult;
import com.aggregator.model.FetchAndSaveReport;
import com.aggregator.model.SourceError;
import com.aggregator.model.SourceInfo;
import com.aggregator.model.UnifiedRecord;

import java.io.PrintStream;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class ConsolePrinter {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneOffset.UTC);
    private static final String ROW_FORMAT = "%-16s  %-16s  %-14s  %s%n";
    private static final int MAX_TITLE_LENGTH = 70;

    private final PrintStream out;
    private final PrintStream err;

    public ConsolePrinter(PrintStream out, PrintStream err) {
        this.out = Objects.requireNonNull(out, "out must not be null");
        this.err = Objects.requireNonNull(err, "err must not be null");
    }

    PrintWriter outWriter() {
        return new PrintWriter(out, true);
    }

    PrintWriter errWriter() {
        return new PrintWriter(err, true);
    }

    public void printFetchReport(FetchAndSaveReport report) {
        AggregationResult result = report.aggregationResult();
        Map<String, Long> countsBySource = result.records().stream()
                .collect(Collectors.groupingBy(UnifiedRecord::source, Collectors.counting()));

        int total = result.succeededSources().size() + result.errors().size();
        out.printf("Polled %d source(s) in parallel in %d ms%n", total, result.totalDurationMs());
        for (String source : result.succeededSources()) {
            out.printf("  [OK]     %-16s %d record(s)%n", source, countsBySource.getOrDefault(source, 0L));
        }
        for (SourceError error : result.errors()) {
            out.printf("  [FAILED] %-16s %s%n", error.sourceName(), error.message());
        }

        if (report.saved()) {
            out.printf("Saved %d record(s) to %s (%s, %s)%n",
                    report.savedCount(), report.outputPath(), report.format(), report.writeMode());
        } else {
            err.println(
                    "Nothing saved: all selected sources failed. File " + report.outputPath() + " was not modified.");
        }
    }

    public void printRecords(List<UnifiedRecord> records, Path file, Optional<String> sourceFilter, boolean verbose) {
        String filterText = sourceFilter.map(source -> " for source '" + source + "'").orElse("");
        if (records.isEmpty()) {
            out.println("No records found in " + file + filterText + ".");
            return;
        }

        if (verbose) {
            records.forEach(this::printRecordDetails);
        } else {
            out.printf(ROW_FORMAT, "SOURCE", "EVENT TIME (UTC)", "METRIC", "TITLE");
            for (UnifiedRecord record : records) {
                out.printf(ROW_FORMAT,
                        record.source(),
                        formatTime(record.eventTime()),
                        formatMetric(record),
                        truncate(record.title()));
            }
        }

        out.printf("Total: %d record(s) from %s%s%n", records.size(), file, filterText);
        if (sourceFilter.isEmpty()) {
            String bySource = records.stream()
                    .collect(Collectors.groupingBy(UnifiedRecord::source, java.util.LinkedHashMap::new,
                            Collectors.counting()))
                    .entrySet().stream()
                    .map(e -> e.getKey() + "=" + e.getValue())
                    .collect(Collectors.joining(", "));
            out.println("By source: " + bySource);
        }
    }

    public void printSources(List<SourceInfo> sources) {
        out.println("Available sources:");
        for (SourceInfo source : sources) {
            out.printf("  %-16s %s%n", source.name(), source.description());
        }
    }

    public void error(String message) {
        err.println("Error: " + message);
    }

    private void printRecordDetails(UnifiedRecord record) {
        Map<String, Function<UnifiedRecord, Object>> fields = new java.util.LinkedHashMap<>();
        fields.put("source", UnifiedRecord::source);
        fields.put("externalId", UnifiedRecord::externalId);
        fields.put("title", UnifiedRecord::title);
        fields.put("category", UnifiedRecord::category);
        fields.put("summary", UnifiedRecord::summary);
        fields.put("metric", ConsolePrinter::formatMetric);
        fields.put("url", UnifiedRecord::url);
        fields.put("eventTime", UnifiedRecord::eventTime);
        fields.put("fetchedAt", UnifiedRecord::fetchedAt);
        fields.put("tags", r -> String.join(", ", r.tags()));

        out.println("----------------------------------------");
        fields.forEach((name, getter) -> out.printf("  %-11s %s%n", name + ":", getter.apply(record)));
    }

    private static String formatTime(Instant time) {
        return time == null ? "-" : TIME_FORMAT.format(time);
    }

    private static String formatMetric(UnifiedRecord record) {
        if (record.metricValue() == null) {
            return "-";
        }
        String value = BigDecimal.valueOf(record.metricValue()).stripTrailingZeros().toPlainString();
        return record.metricUnit() == null ? value : value + " " + record.metricUnit();
    }

    private static String truncate(String text) {
        if (text == null) {
            return "-";
        }
        String singleLine = text.replaceAll("\\s+", " ").strip();
        return singleLine.length() <= MAX_TITLE_LENGTH
                ? singleLine
                : singleLine.substring(0, MAX_TITLE_LENGTH - 3) + "...";
    }
}
