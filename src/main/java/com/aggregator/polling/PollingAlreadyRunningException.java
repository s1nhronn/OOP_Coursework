package com.aggregator.polling;

public class PollingAlreadyRunningException extends Exception {

    public PollingAlreadyRunningException(String message) {
        super(message);
    }
}
