package com.aggregator.web.dto;

import com.aggregator.polling.PollingStartParams;

import java.util.List;
import java.util.Map;

public record PollingStartRequest(
        Map<String, List<Map<String, String>>> sources,
        Integer n,
        Integer t,
        String format,
        String mode,
        String outputPath,
        Integer limit) {

    public PollingStartParams toStartParams() {
        return new PollingStartParams(sources, n, t, format, mode, outputPath, limit);
    }
}
