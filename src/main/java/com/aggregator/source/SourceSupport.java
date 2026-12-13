package com.aggregator.source;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class SourceSupport {

    private static final Pattern DECIMAL_PATTERN = Pattern.compile("^[+-]?(\\d+(\\.\\d+)?|\\.\\d+)$");
    private static final Pattern INTEGER_PATTERN = Pattern.compile("^[+-]?\\d{1,9}$");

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
        T value = mapper.readValue(body, type);
        if (value == null) {
            throw new SourceParseException(sourceName + ": empty JSON response");
        }
        return value;
    }

    static Map<String, String> sanitizeAndCheckKeys(
            String sourceName, Map<String, String> rawParams, Set<String> allowedKeys)
            throws InvalidSourceParametersException {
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

    static String requireParam(String sourceName, Map<String, String> sanitized, String key)
            throws InvalidSourceParametersException {
        String value = sanitized.get(key);
        if (value == null || value.isBlank()) {
            throw new InvalidSourceParametersException(
                    "Invalid parameters for source '" + sourceName + "': missing required parameter '" + key + "'");
        }
        return value;
    }

    static double parseFiniteDouble(String sourceName, String key, String raw, double min, double max)
            throws InvalidSourceParametersException {
        if (!DECIMAL_PATTERN.matcher(raw).matches()) {
            throw new InvalidSourceParametersException(
                    "Invalid parameters for source '" + sourceName + "': '" + key
                            + "' must be a valid decimal number, but was '" + raw + "'");
        }
        double parsed = Double.parseDouble(raw);
        if (!Double.isFinite(parsed) || parsed < min || parsed > max) {
            throw new InvalidSourceParametersException(
                    "Invalid parameters for source '" + sourceName + "': '" + key
                            + "' must be between " + min + " and " + max + ", but was '" + raw + "'");
        }
        return parsed;
    }

    static String canonicalDecimal(String raw) {
        BigDecimal normalized = new BigDecimal(raw).stripTrailingZeros();
        if (normalized.compareTo(BigDecimal.ZERO) == 0) {
            return "0";
        }
        return normalized.toPlainString();
    }

    static int parseIntInRange(String sourceName, String key, String raw, int min, int max)
            throws InvalidSourceParametersException {
        if (!INTEGER_PATTERN.matcher(raw).matches()) {
            throw new InvalidSourceParametersException(
                    "Invalid parameters for source '" + sourceName + "': '" + key
                            + "' must be an integer, but was '" + raw + "'");
        }
        int parsed = Integer.parseInt(raw);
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
