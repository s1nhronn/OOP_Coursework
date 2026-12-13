package com.aggregator.source;

import com.aggregator.http.ApiHttpException;
import com.aggregator.http.HttpClientGateway;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.UnifiedRecord;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public final class OpenMeteoApiSource implements ApiSource {

    public static final String NAME = "open-meteo";

    private static final String CURRENT_VARIABLES = "temperature_2m,relative_humidity_2m,wind_speed_10m,weather_code";
    private static final String HOURLY_VARIABLES = "temperature_2m,wind_speed_10m";
    private static final String DEFAULT_TEMPERATURE_UNIT = "°C";
    private static final String DEFAULT_FORECAST_DAYS = "1";
    private static final String DEFAULT_TIMEZONE = "UTC";
    private static final Set<String> ALLOWED_KEYS = Set.of("latitude", "longitude", "forecast_days", "timezone");
    private static final Pattern ZONE_OFFSET_PATTERN =
            Pattern.compile("^(?:Z|[+-](?:(?:0\\d|1[0-7]):[0-5]\\d|18:00))$");

    private final HttpClientGateway http;
    private final JsonMapper mapper;
    private final Clock clock;
    private final String baseUrl;

    public OpenMeteoApiSource(
            HttpClientGateway http,
            JsonMapper mapper,
            Clock clock,
            @Value("${aggregator.sources.open-meteo.base-url}") String baseUrl) {
        this.http = Objects.requireNonNull(http, "http must not be null");
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.baseUrl = Objects.requireNonNull(baseUrl, "baseUrl must not be null");
    }

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return "Open-Meteo: current weather and hourly forecast";
    }

    @Override
    public Map<String, String> validateAndNormalizeParams(Map<String, String> rawParams)
            throws InvalidSourceParametersException {
        Map<String, String> sanitized = SourceSupport.sanitizeAndCheckKeys(NAME, rawParams, ALLOWED_KEYS);

        String latRaw = SourceSupport.requireParam(NAME, sanitized, "latitude");
        SourceSupport.parseFiniteDouble(NAME, "latitude", latRaw, -90.0, 90.0);

        String lonRaw = SourceSupport.requireParam(NAME, sanitized, "longitude");
        SourceSupport.parseFiniteDouble(NAME, "longitude", lonRaw, -180.0, 180.0);

        Map<String, String> normalized = new LinkedHashMap<>();
        normalized.put("latitude", latRaw);
        normalized.put("longitude", lonRaw);

        if (sanitized.containsKey("forecast_days")) {
            int days = SourceSupport.parseIntInRange(NAME, "forecast_days", sanitized.get("forecast_days"), 1, 16);
            normalized.put("forecast_days", Integer.toString(days));
        }

        if (sanitized.containsKey("timezone")) {
            String timezone = sanitized.get("timezone");
            if (!isValidTimezone(timezone)) {
                throw new InvalidSourceParametersException(
                        "Invalid parameters for source '" + NAME + "': invalid timezone '" + timezone + "'");
            }
            normalized.put("timezone", timezone);
        }

        return Collections.unmodifiableMap(normalized);
    }

    private static boolean isValidTimezone(String timezone) {
        return "auto".equals(timezone)
                || ZoneId.getAvailableZoneIds().contains(timezone)
                || ZONE_OFFSET_PATTERN.matcher(timezone).matches();
    }

    @Override
    public Map<String, String> canonicalTaskParams(Map<String, String> normalizedParams, FetchOptions options)
            throws InvalidSourceParametersException {
        Objects.requireNonNull(options, "options must not be null");
        Map<String, String> normalized = validateAndNormalizeParams(normalizedParams);
        Map<String, String> canonical = new LinkedHashMap<>();
        canonical.put("latitude", SourceSupport.canonicalDecimal(normalized.get("latitude")));
        canonical.put("longitude", SourceSupport.canonicalDecimal(normalized.get("longitude")));
        canonical.put("forecast_days", normalized.getOrDefault("forecast_days", DEFAULT_FORECAST_DAYS));
        canonical.put("timezone", normalized.getOrDefault("timezone", DEFAULT_TIMEZONE));
        return Collections.unmodifiableMap(canonical);
    }

    @Override
    public List<UnifiedRecord> fetch(Map<String, String> params, FetchOptions options)
            throws IOException, InterruptedException, ApiHttpException, SourceParseException,
            InvalidSourceParametersException {
        Objects.requireNonNull(options, "options must not be null");
        Map<String, String> normalized = validateAndNormalizeParams(params);

        Map<String, String> queryParams = new LinkedHashMap<>();
        queryParams.put("latitude", normalized.get("latitude"));
        queryParams.put("longitude", normalized.get("longitude"));
        queryParams.put("current", CURRENT_VARIABLES);
        queryParams.put("hourly", HOURLY_VARIABLES);
        queryParams.put("forecast_days", normalized.getOrDefault("forecast_days", DEFAULT_FORECAST_DAYS));
        queryParams.put("timezone", normalized.getOrDefault("timezone", DEFAULT_TIMEZONE));
        URI uri = SourceSupport.buildUri(baseUrl, queryParams);

        String body = http.get(uri).body();
        ForecastDto forecast = SourceSupport.parse(mapper, body, ForecastDto.class, NAME);
        return map(forecast, uri, options.limit());
    }

    private List<UnifiedRecord> map(ForecastDto forecast, URI uri, int limit) throws SourceParseException {
        if (forecast.current() == null || forecast.current().time() == null) {
            throw new SourceParseException(NAME + ": response has no 'current' block");
        }
        if (forecast.hourly() == null || forecast.hourly().time() == null) {
            throw new SourceParseException(NAME + ": response has no 'hourly' block");
        }

        Instant fetchedAt = clock.instant();
        ZoneOffset offset = ZoneOffset.ofTotalSeconds(forecast.utcOffsetSeconds());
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

    private static Instant parseTime(String localTime, ZoneOffset offset) throws SourceParseException {
        if (localTime == null || localTime.isBlank()) {
            throw new SourceParseException(NAME + ": missing time value");
        }
        return LocalDateTime.parse(localTime).toInstant(offset);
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
