package com.aggregator.source;

import com.aggregator.http.HttpClientGateway;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.UnifiedRecord;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class OpenMeteoApiSource implements ApiSource {

    public static final String NAME = "open-meteo";

    private static final String CURRENT_VARIABLES = "temperature_2m,relative_humidity_2m,wind_speed_10m,weather_code";
    private static final String HOURLY_VARIABLES = "temperature_2m,wind_speed_10m";
    private static final String DEFAULT_TEMPERATURE_UNIT = "°C";

    private final HttpClientGateway http;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final String baseUrl;
    private final double latitude;
    private final double longitude;

    public OpenMeteoApiSource(HttpClientGateway http, ObjectMapper mapper, Clock clock,
            String baseUrl, double latitude, double longitude) {
        this.http = Objects.requireNonNull(http, "http must not be null");
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.baseUrl = Objects.requireNonNull(baseUrl, "baseUrl must not be null");
        this.latitude = latitude;
        this.longitude = longitude;
    }

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return String.format(Locale.ROOT,
                "Open-Meteo: current weather and hourly forecast for (%.4f, %.4f)", latitude, longitude);
    }

    @Override
    public List<UnifiedRecord> fetch(FetchOptions options) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("latitude", Double.toString(latitude));
        params.put("longitude", Double.toString(longitude));
        params.put("current", CURRENT_VARIABLES);
        params.put("hourly", HOURLY_VARIABLES);
        params.put("forecast_days", "1");
        params.put("timezone", "UTC");
        URI uri = SourceSupport.buildUri(baseUrl, params);

        String body = http.get(uri).body();
        ForecastDto forecast = SourceSupport.parse(mapper, body, ForecastDto.class, NAME);
        return map(forecast, uri, options.limit());
    }

    private List<UnifiedRecord> map(ForecastDto forecast, URI uri, int limit) {
        if (forecast.current() == null || forecast.current().time() == null) {
            throw new SourceParseException(NAME + ": response has no 'current' block");
        }
        if (forecast.hourly() == null || forecast.hourly().time() == null) {
            throw new SourceParseException(NAME + ": response has no 'hourly' block");
        }

        Instant fetchedAt = clock.instant();
        ZoneOffset offset = parseOffset(forecast.utcOffsetSeconds());
        String location = String.format(Locale.ROOT, "(%.4f, %.4f)", forecast.latitude(), forecast.longitude());
        List<String> baseTags = new ArrayList<>();
        if (forecast.timezone() != null && !forecast.timezone().isBlank()) {
            baseTags.add("timezone:" + forecast.timezone());
        }
        if (forecast.elevation() != null) {
            baseTags.add("elevation:" + forecast.elevation() + "m");
        }

        List<UnifiedRecord> records = new ArrayList<>(limit);

        CurrentDto current = forecast.current();
        Instant currentTime = parseTime(current.time(), offset);
        records.add(new UnifiedRecord(
                NAME,
                "current-" + current.time(),
                "Current weather at " + location,
                "weather",
                String.format(Locale.ROOT, "humidity %s%s, wind %s %s, WMO code %s",
                        orNa(current.relativeHumidity()), unit(forecast.currentUnits(), "relative_humidity_2m", "%"),
                        orNa(current.windSpeed()), unit(forecast.currentUnits(), "wind_speed_10m", "km/h"),
                        orNa(current.weatherCode())),
                current.temperature(),
                unit(forecast.currentUnits(), "temperature_2m", DEFAULT_TEMPERATURE_UNIT),
                uri.toString(),
                currentTime,
                fetchedAt,
                withType(baseTags, "current")));

        HourlyDto hourly = forecast.hourly();
        int available = hourly.time().size();
        int hourlyCount = Math.min(limit - 1, available);
        for (int i = 0; i < hourlyCount; i++) {
            String time = hourly.time().get(i);
            Instant pointTime = parseTime(time, offset);
            Double windSpeed = valueAt(hourly.windSpeed(), i);
            records.add(new UnifiedRecord(
                    NAME,
                    "hourly-" + time,
                    "Hourly forecast at " + location,
                    "weather",
                    String.format(Locale.ROOT, "wind %s %s",
                            orNa(windSpeed), unit(forecast.hourlyUnits(), "wind_speed_10m", "km/h")),
                    valueAt(hourly.temperature(), i),
                    unit(forecast.hourlyUnits(), "temperature_2m", DEFAULT_TEMPERATURE_UNIT),
                    uri.toString(),
                    pointTime,
                    fetchedAt,
                    withType(baseTags, "hourly")));
        }
        return List.copyOf(records);
    }

    private static ZoneOffset parseOffset(int utcOffsetSeconds) {
        try {
            return ZoneOffset.ofTotalSeconds(utcOffsetSeconds);
        } catch (DateTimeException e) {
            throw new SourceParseException(NAME + ": invalid utc_offset_seconds " + utcOffsetSeconds, e);
        }
    }

    private static Instant parseTime(String localTime, ZoneOffset offset) {
        if (localTime == null || localTime.isBlank()) {
            throw new SourceParseException(NAME + ": missing time value");
        }
        try {
            return LocalDateTime.parse(localTime).toInstant(offset);
        } catch (DateTimeParseException e) {
            throw new SourceParseException(NAME + ": invalid time value '" + localTime + "'", e);
        }
    }

    private static String orNa(Object value) {
        return value != null ? value.toString() : "n/a";
    }

    private static Double valueAt(List<Double> values, int index) {
        return values != null && index < values.size() ? values.get(index) : null;
    }

    private static String unit(Map<String, String> units, String key, String fallback) {
        return units != null && units.get(key) != null ? units.get(key) : fallback;
    }

    private static List<String> withType(List<String> baseTags, String type) {
        List<String> tags = new ArrayList<>(baseTags);
        tags.add("type:" + type);
        return tags;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ForecastDto(
            double latitude,
            double longitude,
            @JsonProperty("utc_offset_seconds") int utcOffsetSeconds,
            String timezone,
            Double elevation,
            @JsonProperty("current_units") Map<String, String> currentUnits,
            CurrentDto current,
            @JsonProperty("hourly_units") Map<String, String> hourlyUnits,
            HourlyDto hourly) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CurrentDto(
            String time,
            @JsonProperty("temperature_2m") Double temperature,
            @JsonProperty("relative_humidity_2m") Integer relativeHumidity,
            @JsonProperty("wind_speed_10m") Double windSpeed,
            @JsonProperty("weather_code") Integer weatherCode) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record HourlyDto(
            List<String> time,
            @JsonProperty("temperature_2m") List<Double> temperature,
            @JsonProperty("wind_speed_10m") List<Double> windSpeed) {
    }
}
