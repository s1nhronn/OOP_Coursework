package com.aggregator.http;

import java.net.URI;

public class ApiHttpException extends RuntimeException {

    private final int statusCode;
    private final URI uri;

    public ApiHttpException(URI uri, int statusCode, String message) {
        super(message);
        this.uri = uri;
        this.statusCode = statusCode;
    }

    public ApiHttpException(URI uri, String message, Throwable cause) {
        super(message, cause);
        this.uri = uri;
        this.statusCode = -1;
    }

    public int statusCode() {
        return statusCode;
    }

    public URI uri() {
        return uri;
    }
}
