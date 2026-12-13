package com.aggregator.aggregator;

import com.aggregator.source.ApiSource;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Component
public final class SourceRegistry {

    private final Map<String, ApiSource> sourcesByName = new LinkedHashMap<>();

    public SourceRegistry(List<ApiSource> sources) {
        Objects.requireNonNull(sources, "sources must not be null");
        for (ApiSource source : sources) {
            Objects.requireNonNull(source, "source must not be null");
            String key = normalize(source.getName());
            if (sourcesByName.putIfAbsent(key, source) != null) {
                throw new IllegalArgumentException("Duplicate source name: " + source.getName());
            }
        }
    }

    public ApiSource getRequired(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Source name must not be blank. Available sources: "
                    + String.join(", ", availableSourceNames()));
        }
        String key = normalize(name);
        ApiSource source = sourcesByName.get(key);
        if (source == null) {
            throw new IllegalArgumentException("Unknown source '" + name.strip()
                    + "'. Available sources: " + String.join(", ", availableSourceNames()));
        }
        return source;
    }

    public Optional<ApiSource> find(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(sourcesByName.get(normalize(name)));
    }

    public boolean contains(String name) {
        return name != null && !name.isBlank() && sourcesByName.containsKey(normalize(name));
    }

    public List<String> availableSourceNames() {
        return List.copyOf(sourcesByName.keySet());
    }

    public List<ApiSource> allSources() {
        return List.copyOf(Collections.unmodifiableCollection(sourcesByName.values()));
    }

    private static String normalize(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }
}
