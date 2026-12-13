package com.aggregator.source;

import com.aggregator.http.ApiHttpException;
import com.aggregator.http.HttpClientGateway;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.UnifiedRecord;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Component
public final class UsgsEarthquakeApiSource implements ApiSource {

    public static final String NAME = "usgs-earthquake";

    private static final String DEFAULT_ORDER_BY = "time";
    private static final Set<String> ALLOWED_KEYS = Set.of("minmagnitude", "maxmagnitude", "orderby", "limit");
    private static final Set<String> ALLOWED_ORDER_BY = Set.of("time", "time-asc", "magnitude", "magnitude-asc");

    private final HttpClientGateway http;
    private final JsonMapper mapper;
    private final Clock clock;
    private final String baseUrl;

    public UsgsEarthquakeApiSource(
            HttpClientGateway http,
            JsonMapper mapper,
            Clock clock,
            @Value("${aggregator.sources.usgs-earthquake.base-url}") String baseUrl) {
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
        return "USGS: latest earthquakes in GeoJSON format";
    }

    @Override
    public Map<String, String> validateAndNormalizeParams(Map<String, String> rawParams)
            throws InvalidSourceParametersException {
        Map<String, String> sanitized = SourceSupport.sanitizeAndCheckKeys(NAME, rawParams, ALLOWED_KEYS);

        String minMagRaw = SourceSupport.requireParam(NAME, sanitized, "minmagnitude");
        double minMag = SourceSupport.parseFiniteDouble(NAME, "minmagnitude", minMagRaw, 0.0, 10.0);

        Map<String, String> normalized = new LinkedHashMap<>();
        normalized.put("minmagnitude", minMagRaw);

        if (sanitized.containsKey("maxmagnitude")) {
            String maxMagRaw = sanitized.get("maxmagnitude");
            double maxMag = SourceSupport.parseFiniteDouble(NAME, "maxmagnitude", maxMagRaw, 0.0, 10.0);
            if (maxMag < minMag) {
                throw new InvalidSourceParametersException(
                        "Invalid parameters for source '" + NAME
                                + "': 'maxmagnitude' must be >= 'minmagnitude'");
            }
            normalized.put("maxmagnitude", maxMagRaw);
        }

        if (sanitized.containsKey("orderby")) {
            String orderBy = sanitized.get("orderby");
            if (!ALLOWED_ORDER_BY.contains(orderBy)) {
                throw new InvalidSourceParametersException(
                        "Invalid parameters for source '" + NAME + "': 'orderby' must be one of "
                                + ALLOWED_ORDER_BY + ", but was '" + orderBy + "'");
            }
            normalized.put("orderby", orderBy);
        }

        if (sanitized.containsKey("limit")) {
            int limit = SourceSupport.parseIntInRange(NAME, "limit", sanitized.get("limit"), 1, FetchOptions.MAX_LIMIT);
            normalized.put("limit", Integer.toString(limit));
        }

        return Collections.unmodifiableMap(normalized);
    }

    @Override
    public Map<String, String> canonicalTaskParams(Map<String, String> normalizedParams, FetchOptions options)
            throws InvalidSourceParametersException {
        Objects.requireNonNull(options, "options must not be null");
        Map<String, String> normalized = validateAndNormalizeParams(normalizedParams);
        Map<String, String> canonical = new LinkedHashMap<>();
        canonical.put("minmagnitude", SourceSupport.canonicalDecimal(normalized.get("minmagnitude")));
        if (normalized.containsKey("maxmagnitude")) {
            canonical.put("maxmagnitude", SourceSupport.canonicalDecimal(normalized.get("maxmagnitude")));
        }
        canonical.put("orderby", normalized.getOrDefault("orderby", DEFAULT_ORDER_BY));
        canonical.put("limit", normalized.getOrDefault("limit", Integer.toString(options.limit())));
        return Collections.unmodifiableMap(canonical);
    }

    @Override
    public List<UnifiedRecord> fetch(Map<String, String> params, FetchOptions options)
            throws IOException, InterruptedException, ApiHttpException, SourceParseException,
            InvalidSourceParametersException {
        Objects.requireNonNull(options, "options must not be null");
        Map<String, String> normalized = validateAndNormalizeParams(params);

        int effectiveLimit = normalized.containsKey("limit")
                ? Integer.parseInt(normalized.get("limit"))
                : options.limit();

        Map<String, String> queryParams = new LinkedHashMap<>();
        queryParams.put("format", "geojson");
        queryParams.put("minmagnitude", normalized.get("minmagnitude"));
        if (normalized.containsKey("maxmagnitude")) {
            queryParams.put("maxmagnitude", normalized.get("maxmagnitude"));
        }
        queryParams.put("limit", Integer.toString(effectiveLimit));
        queryParams.put("orderby", normalized.getOrDefault("orderby", DEFAULT_ORDER_BY));
        URI uri = SourceSupport.buildUri(baseUrl, queryParams);

        String body = http.get(uri).body();
        FeatureCollectionDto collection = SourceSupport.parse(mapper, body, FeatureCollectionDto.class, NAME);
        if (collection.features() == null) {
            throw new SourceParseException(NAME + ": response has no 'features' array");
        }

        Instant fetchedAt = clock.instant();
        List<FeatureDto> features = collection.features();
        int count = Math.min(effectiveLimit, features.size());
        List<UnifiedRecord> records = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            records.add(toRecord(features.get(i), fetchedAt));
        }
        return List.copyOf(records);
    }

    private static UnifiedRecord toRecord(FeatureDto feature, Instant fetchedAt) throws SourceParseException {
        if (feature == null || feature.id() == null || feature.id().isBlank() || feature.properties() == null) {
            throw new SourceParseException(NAME + ": feature without 'id' or 'properties'");
        }
        PropertiesDto props = feature.properties();

        List<String> tags = new ArrayList<>();
        if (props.status() != null && !props.status().isBlank()) {
            tags.add("status:" + props.status());
        }
        if (props.tsunami() != null) {
            tags.add("tsunami:" + props.tsunami());
        }
        if (props.net() != null && !props.net().isBlank()) {
            tags.add("net:" + props.net());
        }
        if (props.alert() != null && !props.alert().isBlank()) {
            tags.add("alert:" + props.alert());
        }

        return new UnifiedRecord(
                NAME,
                feature.id(),
                props.title(),
                props.type(),
                String.format(Locale.ROOT, "place: %s; depth: %s km; significance: %s",
                        orNa(props.place()), orNa(depth(feature.geometry())), orNa(props.sig())),
                props.mag(),
                props.magType() != null ? props.magType() : "mag",
                props.url(),
                props.time() != null ? Instant.ofEpochMilli(props.time()) : null,
                fetchedAt,
                tags);
    }

    private static String orNa(Object value) {
        return value != null ? value.toString() : "n/a";
    }

    private static Double depth(GeometryDto geometry) {
        if (geometry == null || geometry.coordinates() == null || geometry.coordinates().size() < 3) {
            return null;
        }
        return geometry.coordinates().get(2);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record FeatureCollectionDto(List<FeatureDto> features) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record FeatureDto(String id, PropertiesDto properties, GeometryDto geometry) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PropertiesDto(
            Double mag,
            String place,
            Long time,
            String url,
            String alert,
            String status,
            Integer tsunami,
            Integer sig,
            String net,
            String magType,
            String type,
            String title) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GeometryDto(List<Double> coordinates) {
    }
}
