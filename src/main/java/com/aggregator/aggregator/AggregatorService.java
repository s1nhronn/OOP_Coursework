package com.aggregator.aggregator;

import com.aggregator.http.ApiHttpException;
import com.aggregator.model.PollTask;
import com.aggregator.model.SourceFetchResult;
import com.aggregator.model.SourceFetchResult.Failure;
import com.aggregator.model.SourceFetchResult.FailureKind;
import com.aggregator.model.SourceFetchResult.Success;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.source.ApiSource;
import com.aggregator.source.InvalidSourceParametersException;
import com.aggregator.source.SourceParseException;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.DateTimeException;
import java.util.List;
import java.util.Objects;

@Service
public final class AggregatorService {

    private final SourceRegistry sourceRegistry;

    public AggregatorService(SourceRegistry sourceRegistry) {
        this.sourceRegistry = Objects.requireNonNull(sourceRegistry, "sourceRegistry must not be null");
    }

    public SourceFetchResult fetch(PollTask task) {
        Objects.requireNonNull(task, "task must not be null");
        ApiSource source = sourceRegistry.getRequired(task.sourceName());

        long startNanos = System.nanoTime();
        try {
            List<UnifiedRecord> records = source.fetch(task.params(), task.options());
            return new Success(source.getName(), records, elapsedMs(startNanos));
        } catch (HttpTimeoutException e) {
            return new Failure(source.getName(), FailureKind.TIMEOUT, null, describe(e), elapsedMs(startNanos));
        } catch (ApiHttpException e) {
            return new Failure(
                    source.getName(), FailureKind.HTTP_ERROR, e.statusCode(), describe(e), elapsedMs(startNanos));
        } catch (SourceParseException | JacksonException | DateTimeException e) {
            return new Failure(source.getName(), FailureKind.PARSE_ERROR, null, describe(e), elapsedMs(startNanos));
        } catch (IOException e) {
            return new Failure(source.getName(), FailureKind.IO_ERROR, null, describe(e), elapsedMs(startNanos));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Failure(source.getName(), FailureKind.INTERRUPTED, null, describe(e), elapsedMs(startNanos));
        } catch (InvalidSourceParametersException | RuntimeException e) {
            return new Failure(source.getName(), FailureKind.UNEXPECTED, null, describe(e), elapsedMs(startNanos));
        }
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
