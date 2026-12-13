package com.aggregator.aggregator;

import com.aggregator.http.ApiHttpException;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.PollTask;
import com.aggregator.model.SourceFetchResult;
import com.aggregator.model.SourceFetchResult.FailureKind;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.source.ApiSource;
import com.aggregator.source.SourceParseException;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AggregatorServiceTest {

    @Test
    void fetchReturnsSuccessAndFailureKindsForAllExceptionTypes() throws Exception {
        ApiSource source = mock(ApiSource.class);
        when(source.getName()).thenReturn("open-meteo");
        AggregatorService service = new AggregatorService(new SourceRegistry(List.of(source)));
        PollTask task = new PollTask("open-meteo", Map.of("latitude", "55.7558", "longitude", "37.6173"),
                FetchOptions.defaults());

        UnifiedRecord record = new UnifiedRecord(
                "open-meteo", "id-1", "Title", "weather", "summary",
                10.0, "°C", "https://example.com", Instant.now(), Instant.now(), List.of("t1"));
        doReturn(List.of(record)).when(source).fetch(any(), any());

        SourceFetchResult successResult = service.fetch(task);
        assertThat(successResult).isInstanceOf(SourceFetchResult.Success.class);
        assertThat(((SourceFetchResult.Success) successResult).records()).containsExactly(record);

        doThrow(new HttpTimeoutException("request timed out")).when(source).fetch(any(), any());
        assertFailure(service.fetch(task), FailureKind.TIMEOUT, "TIMEOUT");

        doThrow(new ApiHttpException(URI.create("https://example.com"), 503, "down")).when(source).fetch(any(), any());
        assertFailure(service.fetch(task), FailureKind.HTTP_ERROR, "ERROR(HTTP_503)");

        doThrow(new SourceParseException("bad json")).when(source).fetch(any(), any());
        assertFailure(service.fetch(task), FailureKind.PARSE_ERROR, "ERROR(SourceParseException)");

        doThrow(mock(JacksonException.class)).when(source).fetch(any(), any());
        assertFailure(service.fetch(task), FailureKind.PARSE_ERROR, "ERROR(SourceParseException)");

        doThrow(new DateTimeException("bad date")).when(source).fetch(any(), any());
        assertFailure(service.fetch(task), FailureKind.PARSE_ERROR, "ERROR(SourceParseException)");

        doThrow(new IOException("reset")).when(source).fetch(any(), any());
        assertFailure(service.fetch(task), FailureKind.IO_ERROR, "ERROR(IOException)");

        doThrow(new IllegalStateException("boom")).when(source).fetch(any(), any());
        assertFailure(service.fetch(task), FailureKind.UNEXPECTED, "ERROR(Unexpected)");
    }

    @Test
    void fetchRestoresInterruptFlagAndReturnsInterruptedFailure() throws Exception {
        ApiSource source = mock(ApiSource.class);
        when(source.getName()).thenReturn("open-meteo");
        when(source.fetch(any(), any())).thenThrow(new InterruptedException("thread interrupted"));

        AggregatorService service = new AggregatorService(new SourceRegistry(List.of(source)));
        PollTask task = new PollTask("open-meteo", Map.of("latitude", "55.7558"), FetchOptions.defaults());

        try {
            SourceFetchResult result = service.fetch(task);
            assertFailure(result, FailureKind.INTERRUPTED, "INTERRUPTED");
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void pollTaskFormatsParamsCanonically() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("latitude", "55.7558");
        params.put("longitude", "37.6173");

        PollTask withParams = new PollTask("open-meteo", params, FetchOptions.defaults());
        PollTask emptyParams = new PollTask("open-meteo", Map.of(), FetchOptions.defaults());

        assertThat(withParams.formattedParams()).isEqualTo("latitude=55.7558,longitude=37.6173");
        assertThat(emptyParams.formattedParams()).isEqualTo("-");
    }

    private static void assertFailure(SourceFetchResult result, FailureKind expectedKind, String expectedAudit) {
        assertThat(result).isInstanceOf(SourceFetchResult.Failure.class);
        SourceFetchResult.Failure failure = (SourceFetchResult.Failure) result;
        assertThat(failure.kind()).isEqualTo(expectedKind);
        assertThat(failure.auditResult()).isEqualTo(expectedAudit);
    }
}
