package com.aggregator.model;

import java.time.Instant;

public record SourceError(String sourceName, String message, Instant occurredAt) {
}
