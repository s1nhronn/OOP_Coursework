package com.aggregator.aggregator;

import com.aggregator.model.SourceInfo;
import com.aggregator.source.ApiSource;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class SourceRegistry {

    private final Map<String, ApiSource> sourcesByName = new LinkedHashMap<>();

    public SourceRegistry(List<ApiSource> sources) {
        for (ApiSource source : sources) {
            String key = normalize(source.getName());
            if (sourcesByName.putIfAbsent(key, source) != null) {
                throw new IllegalArgumentException("Duplicate source name: " + source.getName());
            }
        }
    }

    public List<ApiSource> resolve(Collection<String> names, boolean all) {
        if (all) {
            return List.copyOf(sourcesByName.values());
        }
        Set<String> requested = new LinkedHashSet<>();
        for (String name : names) {
            if (name != null && !name.isBlank()) {
                requested.add(normalize(name));
            }
        }
        if (requested.isEmpty()) {
            throw new IllegalArgumentException("No sources selected. Available sources: " + availableNames());
        }

        List<String> unknown = requested.stream().filter(name -> !sourcesByName.containsKey(name)).toList();
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("Unknown source(s): " + String.join(", ", unknown)
                    + ". Available sources: " + availableNames());
        }

        List<ApiSource> selected = new ArrayList<>();
        requested.forEach(name -> selected.add(sourcesByName.get(name)));
        return List.copyOf(selected);
    }

    public List<SourceInfo> listSources() {
        return sourcesByName.values().stream()
                .map(source -> new SourceInfo(source.getName(), source.getDescription()))
                .toList();
    }

    private String availableNames() {
        return String.join(", ", sourcesByName.keySet());
    }

    private static String normalize(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }
}
