package com.aggregator.aggregator;

import com.aggregator.http.ApiHttpException;
import com.aggregator.model.AggregationResult;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.SourceError;
import com.aggregator.model.SourceFetchResult;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.source.ApiSource;
import com.aggregator.source.SourceParseException;

import java.io.IOException;
import java.time.Clock;
import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

public final class AggregatorService {

    private final SourceRegistry sourceRegistry;
    private final Clock clock;

    public AggregatorService(SourceRegistry sourceRegistry, Clock clock) {
        this.sourceRegistry = Objects.requireNonNull(sourceRegistry, "sourceRegistry must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public AggregationResult aggregate(Collection<String> sourceNames, boolean fetchAll, FetchOptions options)
            throws InterruptedException {
        Objects.requireNonNull(options, "options must not be null");
        List<ApiSource> sources = sourceRegistry.resolve(sourceNames, fetchAll);

        long startNanos = System.nanoTime();
        List<SourceFetchResult> results = fetchAll(sources, options);
        long totalMs = elapsedMs(startNanos);

        return collect(results, totalMs);
    }

    private List<SourceFetchResult> fetchAll(List<ApiSource> sources, FetchOptions options)
            throws InterruptedException {
        List<SourceFetchResult> results = new ArrayList<>(sources.size());
        for (ApiSource source : sources) {
            results.add(fetchSafely(source, options));
        }
        return results;
    }

    private static SourceFetchResult fetchSafely(ApiSource source, FetchOptions options)
            throws InterruptedException {
        long startNanos = System.nanoTime();
        try {
            List<UnifiedRecord> records = source.fetch(options);
            return new SourceFetchResult.Success(source.getName(), records, elapsedMs(startNanos));
        } catch (ApiHttpException | SourceParseException | IOException | DateTimeException e) {
            return new SourceFetchResult.Failure(source.getName(), describe(e), elapsedMs(startNanos));
        }
    }

    private AggregationResult collect(List<SourceFetchResult> results, long totalMs) {
        List<UnifiedRecord> records = new ArrayList<>();
        List<SourceError> errors = new ArrayList<>();
        List<String> succeeded = new ArrayList<>();

        for (SourceFetchResult result : results) {
            switch (result) {
                case SourceFetchResult.Success success -> {
                    records.addAll(success.records());
                    succeeded.add(success.sourceName());
                }
                case SourceFetchResult.Failure failure ->
                    errors.add(new SourceError(failure.sourceName(), failure.errorMessage(), clock.instant()));
            }
        }
        return new AggregationResult(records, errors, succeeded, totalMs);
    }

    private static String describe(Throwable error) {
        String message = findMessage(error);
        return error.getClass().getSimpleName() + (message != null ? ": " + message : "");
    }

    private static String findMessage(Throwable error) {
        if (error.getMessage() != null && !error.getMessage().isBlank()) {
            return error.getMessage();
        }
        if (error.getCause() != null) {
            return findMessage(error.getCause());
        }
        return null;
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
