package com.aggregator.cli;

import com.aggregator.aggregator.DataPipelineService;
import picocli.CommandLine.Command;

import java.util.Objects;
import java.util.concurrent.Callable;

@Command(name = "sources", mixinStandardHelpOptions = true, description = "List all available sources.")
public final class SourcesCommand implements Callable<Integer> {

    private final DataPipelineService pipeline;
    private final ConsolePrinter printer;

    public SourcesCommand(DataPipelineService pipeline, ConsolePrinter printer) {
        this.pipeline = Objects.requireNonNull(pipeline, "pipeline must not be null");
        this.printer = Objects.requireNonNull(printer, "printer must not be null");
    }

    @Override
    public Integer call() {
        printer.printSources(pipeline.listSources());
        return 0;
    }
}
