package com.aggregator.source;

import com.aggregator.http.HttpClientGateway;
import com.aggregator.http.HttpResponseData;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.UnifiedRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HackerNewsApiSourceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-13T10:00:00Z");
    private static final String BASE_URL = "https://hn.algolia.com/api/v1/search";

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final Clock clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    @Test
    void fetchParsesSampleFixtureBuildsExpectedUriAndMapsAllFields() throws Exception {
        String sampleJson = Files.readString(Path.of("docs/samples/hacker-news.json"));
        HttpClientGateway http = mock(HttpClientGateway.class);
        when(http.get(any(URI.class))).thenReturn(new HttpResponseData(200, sampleJson));

        HackerNewsApiSource source = new HackerNewsApiSource(http, mapper, clock, BASE_URL);
        Map<String, String> params = Map.of("query", "java", "tags", "story");

        List<UnifiedRecord> records = source.fetch(params, new FetchOptions(5));

        ArgumentCaptor<URI> uriCaptor = ArgumentCaptor.forClass(URI.class);
        verify(http).get(uriCaptor.capture());
        assertThat(uriCaptor.getValue().getQuery())
                .contains("query=java")
                .contains("tags=story")
                .contains("hitsPerPage=5");

        assertThat(records).hasSize(5);
        UnifiedRecord first = records.getFirst();
        assertThat(first.source()).isEqualTo("hacker-news");
        assertThat(first.externalId()).isEqualTo("26699106");
        assertThat(first.category()).isEqualTo("story");
        assertThat(first.metricValue()).isEqualTo(4103.0);
        assertThat(first.metricUnit()).isEqualTo("points");
        assertThat(first.summary()).isEqualTo("author: pdoconnell; comments: 932");
        assertThat(first.url()).isEqualTo("https://www.supremecourt.gov/opinions/20pdf/18-956_d18f.pdf");
        assertThat(first.eventTime()).isEqualTo(Instant.parse("2021-04-05T14:04:22Z"));
        assertThat(first.fetchedAt()).isEqualTo(FIXED_NOW);
        assertThat(first.tags()).contains("story", "author_pdoconnell", "story_26699106");
    }

    @Test
    void fetchUsesOverriddenHitsPerPageFromParamsInBothUriAndReturnedRecordsCount() throws Exception {
        String sampleJson = Files.readString(Path.of("docs/samples/hacker-news.json"));
        HttpClientGateway http = mock(HttpClientGateway.class);
        when(http.get(any(URI.class))).thenReturn(new HttpResponseData(200, sampleJson));

        HackerNewsApiSource source = new HackerNewsApiSource(http, mapper, clock, BASE_URL);
        Map<String, String> params = Map.of("query", "java", "hitsPerPage", "2");

        List<UnifiedRecord> records = source.fetch(params, new FetchOptions(5));

        ArgumentCaptor<URI> uriCaptor = ArgumentCaptor.forClass(URI.class);
        verify(http).get(uriCaptor.capture());
        assertThat(uriCaptor.getValue().getQuery()).contains("hitsPerPage=2");
        assertThat(records).hasSize(2);
    }

    @Test
    void fetchFallsBackToHnItemUrlWhenHitUrlIsBlank() throws Exception {
        String json = """
                {"hits":[{"objectID":"99999","title":"Ask HN: Java 25","url":"","author":"dev","points":10,"num_comments":3}]}
                """;
        HttpClientGateway http = mock(HttpClientGateway.class);
        when(http.get(any(URI.class))).thenReturn(new HttpResponseData(200, json));

        HackerNewsApiSource source = new HackerNewsApiSource(http, mapper, clock, BASE_URL);
        List<UnifiedRecord> records = source.fetch(Map.of("query", "java"), FetchOptions.defaults());

        assertThat(records).hasSize(1);
        assertThat(records.getFirst().url()).isEqualTo("https://news.ycombinator.com/item?id=99999");
        assertThat(records.getFirst().eventTime()).isNull();
    }

    @Test
    void validateAndNormalizeParamsRejectsInvalidInputs() {
        HackerNewsApiSource source = new HackerNewsApiSource(mock(HttpClientGateway.class), mapper, clock, BASE_URL);

        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of()))
                .isInstanceOf(InvalidSourceParametersException.class)
                .hasMessageContaining("query");
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("query", "a".repeat(201))))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("query", "java", "tags", "bad tag!")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("query", "java", "hitsPerPage", "0")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("query", "java", "unknown", "val")))
                .isInstanceOf(InvalidSourceParametersException.class);
    }

    @Test
    void canonicalTaskParamsAppliesDefaultTagsAndLimit() throws Exception {
        HackerNewsApiSource source = new HackerNewsApiSource(mock(HttpClientGateway.class), mapper, clock, BASE_URL);

        Map<String, String> compact = source.canonicalTaskParams(Map.of("query", "java"), new FetchOptions(5));
        Map<String, String> explicit = source.canonicalTaskParams(
                Map.of("query", "java", "tags", "story", "hitsPerPage", "5"), new FetchOptions(5));

        assertThat(compact).isEqualTo(explicit);
    }

    @Test
    void fetchThrowsSourceParseExceptionWhenHitsMissingOrObjectIdNull() throws Exception {
        HttpClientGateway http = mock(HttpClientGateway.class);
        HackerNewsApiSource source = new HackerNewsApiSource(http, mapper, clock, BASE_URL);
        Map<String, String> params = Map.of("query", "java");

        when(http.get(any(URI.class))).thenReturn(new HttpResponseData(200, "{}"));
        assertThatThrownBy(() -> source.fetch(params, FetchOptions.defaults()))
                .isInstanceOf(SourceParseException.class)
                .hasMessageContaining("hits");

        when(http.get(any(URI.class))).thenReturn(new HttpResponseData(200, "{\"hits\":[{\"title\":\"No ID\"}]}"));
        assertThatThrownBy(() -> source.fetch(params, FetchOptions.defaults()))
                .isInstanceOf(SourceParseException.class)
                .hasMessageContaining("objectID");

        when(http.get(any(URI.class)))
                .thenReturn(new HttpResponseData(200, "{\"hits\":[{\"objectID\":\"   \",\"title\":\"Blank ID\"}]}"));
        assertThatThrownBy(() -> source.fetch(params, FetchOptions.defaults()))
                .isInstanceOf(SourceParseException.class)
                .hasMessageContaining("objectID");
    }
}
