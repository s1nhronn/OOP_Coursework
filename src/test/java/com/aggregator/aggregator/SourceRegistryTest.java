package com.aggregator.aggregator;

import com.aggregator.source.ApiSource;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SourceRegistryTest {

    @Test
    void lookupWorksCaseInsensitivelyAndTracksAvailableNames() {
        ApiSource meteo = mockSource("open-meteo");
        ApiSource hn = mockSource("hacker-news");
        SourceRegistry registry = new SourceRegistry(List.of(meteo, hn));

        assertThat(registry.getRequired("  OPEN-METEO  ")).isSameAs(meteo);
        assertThat(registry.contains("Hacker-News")).isTrue();
        assertThat(registry.contains("unknown")).isFalse();
        assertThat(registry.contains("   ")).isFalse();
        assertThat(registry.contains(null)).isFalse();
        assertThat(registry.availableSourceNames()).containsExactly("open-meteo", "hacker-news");
        assertThat(registry.allSources()).containsExactly(meteo, hn);
    }

    @Test
    void rejectsDuplicateBlankAndUnknownSources() {
        ApiSource first = mockSource("open-meteo");
        ApiSource duplicate = mockSource("OPEN-METEO");

        assertThatThrownBy(() -> new SourceRegistry(List.of(first, duplicate)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate");

        SourceRegistry registry = new SourceRegistry(List.of(first));
        assertThatThrownBy(() -> registry.getRequired("   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("blank");
        assertThatThrownBy(() -> registry.getRequired("missing"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown source");
    }

    private static ApiSource mockSource(String name) {
        ApiSource source = mock(ApiSource.class);
        when(source.getName()).thenReturn(name);
        return source;
    }
}
