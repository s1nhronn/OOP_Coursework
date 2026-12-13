package com.aggregator.source;

import com.aggregator.http.HttpClientGateway;
import com.aggregator.http.HttpResponseData;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.UnifiedRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OpenMeteoApiSourceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-13T10:00:00Z");
    private static final String BASE_URL = "https://api.open-meteo.com/v1/forecast";

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final Clock clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    @Test
    void fetchParsesSampleFixtureBuildsExpectedUriAndMapsCurrentAndHourly() throws Exception {
        String sampleJson = Files.readString(Path.of("docs/samples/open-meteo.json"));
        HttpClientGateway http = mock(HttpClientGateway.class);
        when(http.get(any(URI.class))).thenReturn(new HttpResponseData(200, sampleJson));

        OpenMeteoApiSource source = new OpenMeteoApiSource(http, mapper, clock, BASE_URL);
        Map<String, String> params = Map.of("latitude", "55.7558", "longitude", "37.6173");

        List<UnifiedRecord> records = source.fetch(params, new FetchOptions(4));

        ArgumentCaptor<URI> uriCaptor = ArgumentCaptor.forClass(URI.class);
        verify(http).get(uriCaptor.capture());
        String query = uriCaptor.getValue().getQuery();
        assertThat(uriCaptor.getValue().toString()).startsWith(BASE_URL + "?");
        assertThat(query).contains("latitude=55.7558")
                .contains("longitude=37.6173")
                .contains("forecast_days=1")
                .contains("timezone=UTC");

        assertThat(records).hasSize(4);

        UnifiedRecord current = records.getFirst();
        assertThat(current.source()).isEqualTo("open-meteo");
        assertThat(current.externalId()).isEqualTo("current-2026-11-19T18:15");
        assertThat(current.category()).isEqualTo("weather");
        assertThat(current.metricValue()).isEqualTo(4.4);
        assertThat(current.metricUnit()).isEqualTo("°C");
        assertThat(current.summary()).contains("humidity 98%").contains("wind 7.0 km/h").contains("WMO code 51");
        assertThat(current.eventTime()).isEqualTo(Instant.parse("2026-11-19T18:15:00Z"));
        assertThat(current.fetchedAt()).isEqualTo(FIXED_NOW);
        assertThat(current.tags()).containsExactly("timezone:GMT", "elevation:140.0m", "type:current");

        UnifiedRecord firstHourly = records.get(1);
        assertThat(firstHourly.externalId()).isEqualTo("hourly-2026-11-19T00:00");
        assertThat(firstHourly.metricValue()).isEqualTo(0.6);
        assertThat(firstHourly.tags()).contains("type:hourly");
    }

    @Test
    void fetchPassesOptionalForecastDaysAndTimezoneToUri() throws Exception {
        String sampleJson = Files.readString(Path.of("docs/samples/open-meteo.json"));
        HttpClientGateway http = mock(HttpClientGateway.class);
        when(http.get(any(URI.class))).thenReturn(new HttpResponseData(200, sampleJson));

        OpenMeteoApiSource source = new OpenMeteoApiSource(http, mapper, clock, BASE_URL);
        Map<String, String> params = Map.of(
                "latitude", "52.5200",
                "longitude", "13.4050",
                "forecast_days", "3",
                "timezone", "Europe/Berlin");

        source.fetch(params, new FetchOptions(2));

        ArgumentCaptor<URI> uriCaptor = ArgumentCaptor.forClass(URI.class);
        verify(http).get(uriCaptor.capture());
        assertThat(uriCaptor.getValue().getRawQuery())
                .contains("forecast_days=3")
                .contains("timezone=Europe%2FBerlin");
    }

    @Test
    void validateAndNormalizeParamsCanonicalizesOrderAndValidatesAutoTimezone() throws Exception {
        OpenMeteoApiSource source = new OpenMeteoApiSource(mock(HttpClientGateway.class), mapper, clock, BASE_URL);
        Map<String, String> raw = new LinkedHashMap<>();
        raw.put("timezone", " auto ");
        raw.put("longitude", " 37.6173 ");
        raw.put("forecast_days", "02");
        raw.put("latitude", " 55.7558 ");

        Map<String, String> normalized = source.validateAndNormalizeParams(raw);

        assertThat(List.copyOf(normalized.keySet()))
                .containsExactly("latitude", "longitude", "forecast_days", "timezone");
        assertThat(normalized).containsEntry("latitude", "55.7558")
                .containsEntry("longitude", "37.6173")
                .containsEntry("forecast_days", "2")
                .containsEntry("timezone", "auto");
    }

    @Test
    void validateAndNormalizeParamsRejectsInvalidInputs() {
        OpenMeteoApiSource source = new OpenMeteoApiSource(mock(HttpClientGateway.class), mapper, clock, BASE_URL);

        assertThatThrownBy(() -> source.validateAndNormalizeParams(null))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("latitude", "55.7")))
                .isInstanceOf(InvalidSourceParametersException.class)
                .hasMessageContaining("longitude");
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("latitude", "91.0", "longitude", "10.0")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("latitude", "NaN", "longitude", "10.0")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("latitude", "55.0", "longitude", "-181.0")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(
                Map.of("latitude", "55.0", "longitude", "37.0", "forecast_days", "17")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(
                Map.of("latitude", "55.0", "longitude", "37.0", "timezone", "Mars/Olympus")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(
                Map.of("latitude", "55.0", "longitude", "37.0", "unknown", "x")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("latitude", "55.75d", "longitude", "37.0")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("latitude", "55.75f", "longitude", "37.0")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("latitude", "0x1.0p4", "longitude", "37.0")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("latitude", "Infinity", "longitude", "37.0")))
                .isInstanceOf(InvalidSourceParametersException.class);
        assertThatThrownBy(() -> source.validateAndNormalizeParams(Map.of("latitude", "1e1", "longitude", "37.0")))
                .isInstanceOf(InvalidSourceParametersException.class);
    }

    @Test
    void canonicalTaskParamsNormalizesDecimalsAndAppliesDefaults() throws Exception {
        OpenMeteoApiSource source = new OpenMeteoApiSource(mock(HttpClientGateway.class), mapper, clock, BASE_URL);

        Map<String, String> compact = source.canonicalTaskParams(
                Map.of("latitude", "55.75", "longitude", "-0.0"), FetchOptions.defaults());
        Map<String, String> explicit = source.canonicalTaskParams(
                Map.of("latitude", "+55.750", "longitude", "0.00", "forecast_days", "1", "timezone", "UTC"),
                FetchOptions.defaults());

        assertThat(compact).isEqualTo(explicit);
    }

    @Test
    void fetchThrowsSourceParseExceptionWhenBlocksMissingOrJsonBroken() throws Exception {
        HttpClientGateway http = mock(HttpClientGateway.class);
        OpenMeteoApiSource source = new OpenMeteoApiSource(http, mapper, clock, BASE_URL);
        Map<String, String> params = Map.of("latitude", "55.7558", "longitude", "37.6173");

        when(http.get(any(URI.class))).thenReturn(
                new HttpResponseData(200, "{\"latitude\":55.7,\"longitude\":37.6,\"utc_offset_seconds\":0,\"hourly\":{\"time\":[]}}"));
        assertThatThrownBy(() -> source.fetch(params, FetchOptions.defaults()))
                .isInstanceOf(SourceParseException.class)
                .hasMessageContaining("current");

        when(http.get(any(URI.class))).thenReturn(
                new HttpResponseData(200, "{\"latitude\":55.7,\"longitude\":37.6,\"utc_offset_seconds\":0,\"current\":{\"time\":\"2026-11-19T18:15\"}}"));
        assertThatThrownBy(() -> source.fetch(params, FetchOptions.defaults()))
                .isInstanceOf(SourceParseException.class)
                .hasMessageContaining("hourly");

        when(http.get(any(URI.class))).thenReturn(new HttpResponseData(200, "{not-json"));
        assertThatThrownBy(() -> source.fetch(params, FetchOptions.defaults()))
                .isInstanceOf(JacksonException.class);
    }
}
