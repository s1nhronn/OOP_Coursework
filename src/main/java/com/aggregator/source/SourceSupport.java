package com.aggregator.source;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

final class SourceSupport {

    private SourceSupport() {
    }

    static URI buildUri(String baseUrl, Map<String, String> queryParams) {
        String query = queryParams.entrySet().stream()
                .map(e -> encode(e.getKey()) + "=" + encode(e.getValue()))
                .collect(Collectors.joining("&"));
        return URI.create(query.isEmpty() ? baseUrl : baseUrl + "?" + query);
    }

    static <T> T parse(ObjectMapper mapper, String body, Class<T> type, String sourceName)
            throws SourceParseException {
        if (body == null || body.isBlank()) {
            throw new SourceParseException(sourceName + ": empty JSON response");
        }
        try {
            T value = mapper.readValue(body, type);
            if (value == null) {
                throw new SourceParseException(sourceName + ": empty JSON response");
            }
            return value;
        } catch (JacksonException e) {
            throw new SourceParseException(sourceName + ": invalid JSON response: " + e.getOriginalMessage(), e);
        }
    }

    static Map<String, String> sanitizeAndCheckKeys(
            String sourceName, Map<String, String> rawParams, Set<String> allowedKeys) {
        if (rawParams == null) {
            throw new InvalidSourceParametersException(
                    "Parameters map for source '" + sourceName + "' must not be null");
        }
        Map<String, String> sanitized = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : rawParams.entrySet()) {
            String rawKey = entry.getKey();
            if (rawKey == null || rawKey.isBlank()) {
                throw new InvalidSourceParametersException(
                        "Invalid parameters for source '" + sourceName + "': parameter key must not be blank");
            }
            String key = rawKey.strip();
            if (!allowedKeys.contains(key)) {
                throw new InvalidSourceParametersException(
                        "Invalid parameters for source '" + sourceName + "': unknown parameter '" + key + "'");
            }
            String rawValue = entry.getValue();
            if (rawValue == null || rawValue.isBlank()) {
                throw new InvalidSourceParametersException(
                        "Invalid parameters for source '" + sourceName + "': parameter '" + key
                                + "' must not be blank");
            }
            String value = rawValue.strip();
            if (sanitized.putIfAbsent(key, value) != null) {
                throw new InvalidSourceParametersException(
                        "Invalid parameters for source '" + sourceName + "': duplicate parameter '" + key + "'");
            }
        }
        return sanitized;
    }

    static String requireParam(String sourceName, Map<String, String> sanitized, String key) {
        String value = sanitized.get(key);
        if (value == null || value.isBlank()) {
            throw new InvalidSourceParametersException(
                    "Invalid parameters for source '" + sourceName + "': missing required parameter '" + key + "'");
        }
        return value;
    }

    static double parseFiniteDouble(String sourceName, String key, String raw, double min, double max) {
        double parsed;
        try {
            parsed = Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            throw new InvalidSourceParametersException(
                    "Invalid parameters for source '" + sourceName + "': '" + key
                            + "' must be a valid number, but was '" + raw + "'",
                    e);
        }
        if (!Double.isFinite(parsed) || parsed < min || parsed > max) {
            throw new InvalidSourceParametersException(
                    "Invalid parameters for source '" + sourceName + "': '" + key
                            + "' must be between " + min + " and " + max + ", but was '" + raw + "'");
        }
        return parsed;
    }

    static int parseIntInRange(String sourceName, String key, String raw, int min, int max) {
        int parsed;
        try {
            parsed = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new InvalidSourceParametersException(
                    "Invalid parameters for source '" + sourceName + "': '" + key
                            + "' must be an integer, but was '" + raw + "'",
                    e);
        }
        if (parsed < min || parsed > max) {
            throw new InvalidSourceParametersException(
                    "Invalid parameters for source '" + sourceName + "': '" + key
                            + "' must be between " + min + " and " + max + ", but was '" + raw + "'");
        }
        return parsed;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
