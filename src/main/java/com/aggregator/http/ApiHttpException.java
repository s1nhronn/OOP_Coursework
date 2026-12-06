package com.aggregator.http;

import java.net.URI;

public class ApiHttpException extends Exception {

    private final int statusCode;
    private final URI uri;

    public ApiHttpException(URI uri, int statusCode, String message) {
        super(message);
        this.uri = uri;
        this.statusCode = statusCode;
    }

    public int statusCode() {
        return statusCode;
    }

    public URI uri() {
        return uri;
    }
}
