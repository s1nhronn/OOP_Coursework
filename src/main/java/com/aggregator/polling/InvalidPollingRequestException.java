package com.aggregator.polling;

public class InvalidPollingRequestException extends RuntimeException {

    public InvalidPollingRequestException(String message) {
        super(message);
    }

    public InvalidPollingRequestException(String message, Throwable cause) {
        super(message, cause);
    }
}
