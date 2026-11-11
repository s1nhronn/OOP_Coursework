package com.aggregator.model;

public record FetchOptions(int limit) {

    public static final int DEFAULT_LIMIT = 5;
    public static final int MAX_LIMIT = 100;

    public FetchOptions {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException(
                    "limit must be between 1 and " + MAX_LIMIT + ", but was " + limit);
        }
    }

    public static FetchOptions defaults() {
        return new FetchOptions(DEFAULT_LIMIT);
    }
}
