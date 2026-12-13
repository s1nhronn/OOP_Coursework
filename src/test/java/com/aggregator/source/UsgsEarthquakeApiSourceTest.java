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

class UsgsEarthquakeApiSourceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-13T10:00:00Z");
    private static final String BASE_URL = "https://earthquake.usgs.gov/fdsnws/event/1/query";

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final Clock clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    @Test
    void fetchParsesSampleFixtureBuildsExpectedUriAndMapsAllFields() throws Exception {
        String sampleJson = Files.readString(Path.of("docs/samples/usgs-earthquake.json"));
        HttpClientGateway http = mock(HttpClientGateway.class);
        when(http.get(any(URI.class))).thenReturn(new HttpResponseData(200, sampleJson));

        UsgsEarthquakeApiSource source = new UsgsEarthquakeApiSource(http, mapper, clock, BASE_URL);
        Map<String, String> params = Map.of("minmagnitude", "4.0", "maxmagnitude", "7.5", "orderby", "magnitude");

        List<UnifiedRecord> records = source.fetch(params, new FetchOptions(5));

        ArgumentCaptor<URI> uriCaptor = ArgumentCaptor.forClass(URI.class);
        verify(http).get(uriCaptor.capture());
        assertThat(uriCaptor.getValue().getQuery())
                .contains("format=geojson")
                .contains("minmagnitude=4.0")
                .contains("maxmagnitude=7.5")
                .contains("limit=5")
                .contains("orderby=magnitude");

        assertThat(records).hasSize(5);
        UnifiedRecord first = records.getFirst();
        assertThat(first.source()).isEqualTo("usgs-earthquake");
        assertThat(first.externalId()).isEqualTo("us6000uc0h");
        assertThat(first.title()).isEqualTo("M 4.3 - 170 km NW of Panguna, Papua New Guinea");
        assertThat(first.category()).isEqualTo("earthquake");
        assertThat(first.metricValue()).isEqualTo(4.3);
        assertThat(first.metricUnit()).isEqualTo("mb");
        assertThat(first.summary()).contains("depth: 113.181 km").contains("significance: 284");
        assertThat(first.eventTime()).isEqualTo(Instant.ofEpochMilli(1795102700197L));
        assertThat(first.fetchedAt()).isEqualTo(FIXED_NOW);
        assertThat(first.tags()).containsExactly("status:reviewed", "tsunami:0", "net:us");
    }

    @Test
    void fetchUsesOverriddenLimitFromParamsInBothUriAndReturnedRecordsCount() throws Exception {
        String sampleJson = Files.readString(Path.of("docs/samples/usgs-earthquake.json"));
        HttpClientGateway http = mock(HttpClientGateway.class);
        when(http.get(any(URI.class))).thenReturn(new HttpResponseData(200, sampleJson));

        UsgsEarthquakeApiSource source = new UsgsEarthquakeApiSource(http, mapper, clock, BASE_URL);
        Map<String, String> params = Map.of("minmagnitude", "4.0", "limit", "2");

        List<UnifiedRecord> records = source.fetch(params, new FetchOptions(5));

        ArgumentCaptor<URI> uriCaptor = ArgumentCaptor.forClass(URI.class);
        verify(http).get(uriCaptor.capture());
        assertThat(uriCaptor.getValue().getQuery()).contains("limit=2");
        assertThat(records).hasSize(2);
    }

    @Test
    void validateAndNormalizeParamsRejectsInvalidInputs() {
        UsgsEarthquakeApiSource source = new UsgsEarthquakeApiSource(mock(HttpClientGateway.class), mapper, clock, BASE_URL);

        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of()))
                .isInstanceOf(InvalidSourceParametersException.class)
                .hasMessageContaining("minmagnitude");
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("minmagnitude", "-0.5")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(
                Map.of("minmagnitude", "5.0", "maxmagnitude", "4.0")))
                .isInstanceOf(InvalidSourceParametersException.class)
                .hasMessageContaining("maxmagnitude");
        assertThatThrownBy(() -> source.validateAndNormalizeParams(
                Map.of("minmagnitude", "4.0", "orderby", "invalid")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(
                Map.of("minmagnitude", "4.0", "limit", "101")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(
                Map.of("minmagnitude", "4.0", "unknown", "1")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("minmagnitude", "4.0d")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("minmagnitude", "4.0f")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("minmagnitude", "0x1.0p2")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("minmagnitude", "Infinity")))
                .isInstanceOf(InvalidSourceParametersException.class);
    }

    @Test
    void canonicalTaskParamsNormalizesDecimalsAndAppliesDefaults() throws Exception {
        UsgsEarthquakeApiSource source = new UsgsEarthquakeApiSource(
                mock(HttpClientGateway.class), mapper, clock, BASE_URL);

        Map<String, String> compact = source.canonicalTaskParams(
                Map.of("minmagnitude", "4.0"), new FetchOptions(5));
        Map<String, String> explicit = source.canonicalTaskParams(
                Map.of("minmagnitude", "+4.00", "orderby", "time", "limit", "5"), new FetchOptions(5));

        assertThat(compact).isEqualTo(explicit);
    }

    @Test
    void fetchThrowsSourceParseExceptionWhenFeaturesMissingOrMalformed() throws Exception {
        HttpClientGateway http = mock(HttpClientGateway.class);
        UsgsEarthquakeApiSource source = new UsgsEarthquakeApiSource(http, mapper, clock, BASE_URL);
        Map<String, String> params = Map.of("minmagnitude", "4.0");

        when(http.get(any(URI.class))).thenReturn(new HttpResponseData(200, "{\"type\":\"FeatureCollection\"}"));
        assertThatThrownBy(() -> source.fetch(params, FetchOptions.defaults()))
                .isInstanceOf(SourceParseException.class)
                .hasMessageContaining("features");

        when(http.get(any(URI.class))).thenReturn(new HttpResponseData(200, "{\"features\":[{\"properties\":{}}]}"));
        assertThatThrownBy(() -> source.fetch(params, FetchOptions.defaults()))
                .isInstanceOf(SourceParseException.class)
                .hasMessageContaining("id");

        when(http.get(any(URI.class)))
                .thenReturn(new HttpResponseData(200, "{\"features\":[{\"id\":\"   \",\"properties\":{}}]}"));
        assertThatThrownBy(() -> source.fetch(params, FetchOptions.defaults()))
                .isInstanceOf(SourceParseException.class)
                .hasMessageContaining("id");
    }
}
