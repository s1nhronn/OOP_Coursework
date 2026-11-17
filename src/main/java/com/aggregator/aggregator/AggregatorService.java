package com.aggregator.aggregator;

import com.aggregator.model.AggregationResult;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.SourceError;
import com.aggregator.model.SourceFetchResult;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.source.ApiSource;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.function.Supplier;

public final class AggregatorService {

    private final SourceRegistry sourceRegistry;
    private final Supplier<ExecutorService> executorFactory;
    private final Clock clock;

    public AggregatorService(SourceRegistry sourceRegistry, Supplier<ExecutorService> executorFactory, Clock clock) {
        this.sourceRegistry = Objects.requireNonNull(sourceRegistry, "sourceRegistry must not be null");
        this.executorFactory = Objects.requireNonNull(executorFactory, "executorFactory must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public AggregationResult aggregate(Collection<String> sourceNames, boolean fetchAll, FetchOptions options) {
        Objects.requireNonNull(options, "options must not be null");
        List<ApiSource> sources = sourceRegistry.resolve(sourceNames, fetchAll);

        long startNanos = System.nanoTime();
        List<SourceFetchResult> results = fetchAllInParallel(sources, options);
        long totalMs = elapsedMs(startNanos);

        return collect(results, totalMs);
    }

    private List<SourceFetchResult> fetchAllInParallel(List<ApiSource> sources, FetchOptions options) {
        List<Callable<SourceFetchResult>> tasks = sources.stream()
                .<Callable<SourceFetchResult>>map(source -> () -> fetchSafely(source, options))
                .toList();

        try (ExecutorService executor = executorFactory.get()) {

            List<Future<SourceFetchResult>> futures = executor.invokeAll(tasks);

            List<SourceFetchResult> results = new ArrayList<>(futures.size());
            for (int i = 0; i < futures.size(); i++) {
                results.add(resultOf(futures.get(i), sources.get(i)));
            }
            return results;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Aggregation was interrupted", e);
        }
    }

    private static SourceFetchResult fetchSafely(ApiSource source, FetchOptions options) {
        long startNanos = System.nanoTime();
        try {
            List<UnifiedRecord> records = source.fetch(options);
            return new SourceFetchResult.Success(source.getName(), records, elapsedMs(startNanos));
        } catch (RuntimeException e) {
            return new SourceFetchResult.Failure(source.getName(), describe(e), elapsedMs(startNanos));
        }
    }

    private static SourceFetchResult resultOf(Future<SourceFetchResult> future, ApiSource source) {
        try {
            return future.get();
        } catch (ExecutionException e) {

            return new SourceFetchResult.Failure(source.getName(), describe(e.getCause()), 0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new SourceFetchResult.Failure(source.getName(), "interrupted", 0);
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
        String message = error.getMessage();
        return error.getClass().getSimpleName() + (message != null ? ": " + message : "");
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
