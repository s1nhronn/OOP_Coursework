package com.aggregator.polling;

import java.util.List;
import java.util.Map;

public record PollingStartParams(
        Map<String, List<Map<String, String>>> sources,
        Integer n,
        Integer t,
        String format,
        String mode,
        String outputPath,
        Integer limit) {

    public static PollingStartParams defaults() {
        return new PollingStartParams(null, null, null, null, null, null, null);
    }
}
