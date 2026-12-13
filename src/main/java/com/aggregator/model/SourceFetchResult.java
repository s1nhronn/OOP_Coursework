package com.aggregator.model;

import java.util.List;
import java.util.Objects;

public sealed interface SourceFetchResult permits SourceFetchResult.Success, SourceFetchResult.Failure {

    String sourceName();

    long durationMs();

    enum FailureKind {
        TIMEOUT,
        HTTP_ERROR,
        PARSE_ERROR,
        IO_ERROR,
        INTERRUPTED,
        UNEXPECTED
    }

    record Success(String sourceName, List<UnifiedRecord> records, long durationMs)
            implements SourceFetchResult {
        public Success {
            records = List.copyOf(records);
        }
    }

    record Failure(
            String sourceName,
            FailureKind kind,
            Integer httpStatus,
            String errorMessage,
            long durationMs)
            implements SourceFetchResult {
        public Failure {
            Objects.requireNonNull(kind, "kind must not be null");
        }

        public String auditResult() {
            return switch (kind) {
                case TIMEOUT -> "TIMEOUT";
                case INTERRUPTED -> "INTERRUPTED";
                case HTTP_ERROR -> httpStatus != null ? "ERROR(HTTP_" + httpStatus + ")" : "ERROR(HTTP)";
                case PARSE_ERROR -> "ERROR(SourceParseException)";
                case IO_ERROR -> "ERROR(IOException)";
                case UNEXPECTED -> "ERROR(Unexpected)";
            };
        }
    }
}
