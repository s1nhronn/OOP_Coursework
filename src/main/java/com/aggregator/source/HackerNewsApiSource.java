package com.aggregator.source;

import com.aggregator.http.HttpClientGateway;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.UnifiedRecord;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class HackerNewsApiSource implements ApiSource {

    public static final String NAME = "hacker-news";

    private static final String ITEM_URL_PREFIX = "https://news.ycombinator.com/item?id=";

    private final HttpClientGateway http;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final String baseUrl;
    private final String query;

    public HackerNewsApiSource(HttpClientGateway http, ObjectMapper mapper, Clock clock,
            String baseUrl, String query) {
        this.http = Objects.requireNonNull(http, "http must not be null");
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.baseUrl = Objects.requireNonNull(baseUrl, "baseUrl must not be null");
        this.query = Objects.requireNonNull(query, "query must not be null");
    }

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return "Hacker News (Algolia): stories matching query '" + query + "'";
    }

    @Override
    public List<UnifiedRecord> fetch(FetchOptions options) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("query", query);
        params.put("tags", "story");
        params.put("hitsPerPage", Integer.toString(options.limit()));
        URI uri = SourceSupport.buildUri(baseUrl, params);

        String body = http.get(uri).body();
        SearchResponseDto response = SourceSupport.parse(mapper, body, SearchResponseDto.class, NAME);
        if (response.hits() == null) {
            throw new SourceParseException(NAME + ": response has no 'hits' array");
        }

        Instant fetchedAt = clock.instant();
        return response.hits().stream()
                .limit(options.limit())
                .map(hit -> toRecord(hit, fetchedAt))
                .toList();
    }

    private static UnifiedRecord toRecord(HitDto hit, Instant fetchedAt) {
        if (hit == null || hit.objectID() == null) {
            throw new SourceParseException(NAME + ": hit without 'objectID'");
        }
        String url = hit.url() != null && !hit.url().isBlank() ? hit.url() : ITEM_URL_PREFIX + hit.objectID();

        return new UnifiedRecord(
                NAME,
                hit.objectID(),
                hit.title(),
                "story",
                "author: " + orNa(hit.author()) + "; comments: " + orNa(hit.numComments()),
                hit.points() != null ? hit.points().doubleValue() : null,
                "points",
                url,
                parseTime(hit.createdAt()),
                fetchedAt,
                hit.tags());
    }

    private static String orNa(Object value) {
        return value != null ? value.toString() : "n/a";
    }

    private static Instant parseTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            throw new SourceParseException(NAME + ": invalid created_at value '" + value + "'", e);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SearchResponseDto(List<HitDto> hits) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record HitDto(
            String objectID,
            String title,
            String url,
            String author,
            Integer points,
            @JsonProperty("num_comments") Integer numComments,
            @JsonProperty("created_at") String createdAt,
            @JsonProperty("_tags") List<String> tags) {
    }
}
