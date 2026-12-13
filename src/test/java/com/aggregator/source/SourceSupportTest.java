package com.aggregator.source;

import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourceSupportTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void buildUriWithoutParamsReturnsBaseUrl() {
        URI uri = SourceSupport.buildUri("https://example.com/api", Map.of());

        assertThat(uri).isEqualTo(URI.create("https://example.com/api"));
    }

    @Test
    void buildUriWithParamsPreservesOrderAndUrlEncodesValues() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("query", "spring boot");
        params.put("tag", "java&25");

        URI uri = SourceSupport.buildUri("https://example.com/search", params);

        assertThat(uri.toString()).isEqualTo("https://example.com/search?query=spring+boot&tag=java%2625");
    }

    @Test
    void parseValidJsonReturnsDto() throws SourceParseException {
        SampleDto dto = SourceSupport.parse(mapper, "{\"name\":\"open-meteo\",\"count\":2}", SampleDto.class, "test-api");

        assertThat(dto.name()).isEqualTo("open-meteo");
        assertThat(dto.count()).isEqualTo(2);
    }

    @Test
    void parseNullOrBlankOrNullLiteralThrowsSourceParseException() {
        assertThatThrownBy(() -> SourceSupport.parse(mapper, null, SampleDto.class, "test-api"))
                .isInstanceOf(SourceParseException.class)
                .hasMessageContaining("empty JSON response");

        assertThatThrownBy(() -> SourceSupport.parse(mapper, "   ", SampleDto.class, "test-api"))
                .isInstanceOf(SourceParseException.class)
                .hasMessageContaining("empty JSON response");

        assertThatThrownBy(() -> SourceSupport.parse(mapper, "null", SampleDto.class, "test-api"))
                .isInstanceOf(SourceParseException.class)
                .hasMessageContaining("empty JSON response");
    }

    @Test
    void parseInvalidJsonWrapsJacksonExceptionIntoSourceParseException() {
        assertThatThrownBy(() -> SourceSupport.parse(mapper, "{broken json", SampleDto.class, "test-api"))
                .isInstanceOf(SourceParseException.class)
                .hasMessageContaining("invalid JSON response")
                .hasCauseInstanceOf(JacksonException.class);
    }

    record SampleDto(String name, int count) {
    }
}
