package com.aggregator.source;

public class InvalidSourceParametersException extends RuntimeException {

    public InvalidSourceParametersException(String message) {
        super(message);
    }

    public InvalidSourceParametersException(String message, Throwable cause) {
        super(message, cause);
    }
}
