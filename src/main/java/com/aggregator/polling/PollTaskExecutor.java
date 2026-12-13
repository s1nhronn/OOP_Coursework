package com.aggregator.polling;

import com.aggregator.model.PollTask;

@FunctionalInterface
public interface PollTaskExecutor {

    void execute(PollTask task);
}
