package com.aggregator.source;

import com.aggregator.http.ApiHttpException;
import com.aggregator.http.HttpClientGateway;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.UnifiedRecord;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class UsgsEarthquakeApiSource implements ApiSource {

    public static final String NAME = "usgs-earthquake";

    private final HttpClientGateway http;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final String baseUrl;
    private final double minMagnitude;

    public UsgsEarthquakeApiSource(HttpClientGateway http, ObjectMapper mapper, Clock clock,
            String baseUrl, double minMagnitude) {
        this.http = Objects.requireNonNull(http, "http must not be null");
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.baseUrl = Objects.requireNonNull(baseUrl, "baseUrl must not be null");
        this.minMagnitude = minMagnitude;
    }

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return String.format(Locale.ROOT, "USGS: latest earthquakes with magnitude >= %.1f", minMagnitude);
    }

    @Override
    public List<UnifiedRecord> fetch(FetchOptions options)
            throws IOException, InterruptedException, ApiHttpException, SourceParseException {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("format", "geojson");
        params.put("minmagnitude", Double.toString(minMagnitude));
        params.put("limit", Integer.toString(options.limit()));
        params.put("orderby", "time");
        URI uri = SourceSupport.buildUri(baseUrl, params);

        String body = http.get(uri).body();
        FeatureCollectionDto collection = SourceSupport.parse(mapper, body, FeatureCollectionDto.class, NAME);
        if (collection.features() == null) {
            throw new SourceParseException(NAME + ": response has no 'features' array");
        }

        Instant fetchedAt = clock.instant();
        List<FeatureDto> features = collection.features();
        int count = Math.min(options.limit(), features.size());
        List<UnifiedRecord> records = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            records.add(toRecord(features.get(i), fetchedAt));
        }
        return List.copyOf(records);
    }

    private static UnifiedRecord toRecord(FeatureDto feature, Instant fetchedAt) throws SourceParseException {
        if (feature == null || feature.id() == null || feature.properties() == null) {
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
