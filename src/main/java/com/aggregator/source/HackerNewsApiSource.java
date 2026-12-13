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
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public final class HackerNewsApiSource implements ApiSource {

    public static final String NAME = "hacker-news";

    private static final String ITEM_URL_PREFIX = "https://news.ycombinator.com/item?id=";
    private static final String DEFAULT_TAGS = "story";
    private static final int MAX_QUERY_LENGTH = 200;
    private static final Pattern TAGS_PATTERN = Pattern.compile("[a-zA-Z0-9_(),.-]{1,100}");
    private static final Set<String> ALLOWED_KEYS = Set.of("query", "tags", "hitsPerPage");

    private final HttpClientGateway http;
    private final JsonMapper mapper;
    private final Clock clock;
    private final String baseUrl;

    public HackerNewsApiSource(
            HttpClientGateway http,
            JsonMapper mapper,
            Clock clock,
            @Value("${aggregator.sources.hacker-news.base-url}") String baseUrl) {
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
        return "Hacker News (Algolia): stories search";
    }

    @Override
    public Map<String, String> validateAndNormalizeParams(Map<String, String> rawParams)
            throws InvalidSourceParametersException {
        Map<String, String> sanitized = SourceSupport.sanitizeAndCheckKeys(NAME, rawParams, ALLOWED_KEYS);

        String query = SourceSupport.requireParam(NAME, sanitized, "query");
        if (query.length() > MAX_QUERY_LENGTH) {
            throw new InvalidSourceParametersException(
                    "Invalid parameters for source '" + NAME + "': 'query' length must be <= " + MAX_QUERY_LENGTH);
        }

        Map<String, String> normalized = new LinkedHashMap<>();
        normalized.put("query", query);

        if (sanitized.containsKey("tags")) {
            String tags = sanitized.get("tags");
            if (!TAGS_PATTERN.matcher(tags).matches()) {
                throw new InvalidSourceParametersException(
                        "Invalid parameters for source '" + NAME + "': invalid 'tags' format '" + tags + "'");
            }
            normalized.put("tags", tags);
        }

        if (sanitized.containsKey("hitsPerPage")) {
            int hitsPerPage = SourceSupport.parseIntInRange(
                    NAME, "hitsPerPage", sanitized.get("hitsPerPage"), 1, FetchOptions.MAX_LIMIT);
            normalized.put("hitsPerPage", Integer.toString(hitsPerPage));
        }

        return Collections.unmodifiableMap(normalized);
    }

    @Override
    public Map<String, String> canonicalTaskParams(Map<String, String> normalizedParams, FetchOptions options)
            throws InvalidSourceParametersException {
        Objects.requireNonNull(options, "options must not be null");
        Map<String, String> normalized = validateAndNormalizeParams(normalizedParams);
        Map<String, String> canonical = new LinkedHashMap<>();
        canonical.put("query", normalized.get("query"));
        canonical.put("tags", normalized.getOrDefault("tags", DEFAULT_TAGS));
        canonical.put("hitsPerPage", normalized.getOrDefault("hitsPerPage", Integer.toString(options.limit())));
        return Collections.unmodifiableMap(canonical);
    }

    @Override
    public List<UnifiedRecord> fetch(Map<String, String> params, FetchOptions options)
            throws IOException, InterruptedException, ApiHttpException, SourceParseException,
            InvalidSourceParametersException {
        Objects.requireNonNull(options, "options must not be null");
        Map<String, String> normalized = validateAndNormalizeParams(params);

        int effectiveLimit = normalized.containsKey("hitsPerPage")
                ? Integer.parseInt(normalized.get("hitsPerPage"))
                : options.limit();

        Map<String, String> queryParams = new LinkedHashMap<>();
        queryParams.put("query", normalized.get("query"));
        queryParams.put("tags", normalized.getOrDefault("tags", DEFAULT_TAGS));
        queryParams.put("hitsPerPage", Integer.toString(effectiveLimit));
        URI uri = SourceSupport.buildUri(baseUrl, queryParams);

        String body = http.get(uri).body();
        SearchResponseDto response = SourceSupport.parse(mapper, body, SearchResponseDto.class, NAME);
        if (response.hits() == null) {
            throw new SourceParseException(NAME + ": response has no 'hits' array");
        }

        Instant fetchedAt = clock.instant();
        List<HitDto> hits = response.hits();
        int count = Math.min(effectiveLimit, hits.size());
        List<UnifiedRecord> records = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            records.add(toRecord(hits.get(i), fetchedAt));
        }
        return List.copyOf(records);
    }

    private static UnifiedRecord toRecord(HitDto hit, Instant fetchedAt) throws SourceParseException {
        if (hit == null || hit.objectID() == null || hit.objectID().isBlank()) {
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
        return Instant.parse(value);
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
