package com.aggregator.source;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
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

    static <T> T parse(ObjectMapper mapper, String body, Class<T> type, String sourceName) {
        try {
            T value = mapper.readValue(body, type);
            if (value == null) {
                throw new SourceParseException(sourceName + ": empty JSON response");
            }
            return value;
        } catch (JsonProcessingException e) {
            throw new SourceParseException(
                    sourceName + ": invalid JSON response (" + e.getOriginalMessage() + ")", e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
