package com.aggregator.cli;

import com.aggregator.aggregator.DataPipelineService;
import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.storage.StorageException;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;

@Command(name = "read", mixinStandardHelpOptions = true, description = "Read a previously saved file and print its records.")
public final class ReadCommand implements Callable<Integer> {

    @Option(names = "--input", paramLabel = "PATH", description = "File to read (default: data/result.json or data/result.csv).")
    Path input;

    @Option(names = "--format", paramLabel = "FORMAT", description = "File format: ${COMPLETION-CANDIDATES}. "
            + "If omitted, it is determined strictly by the file extension (.json/.csv).")
    StorageFormat format;

    @Option(names = "--source", paramLabel = "NAME", description = "Show only records of this source, e.g. usgs-earthquake.")
    String source;

    @Option(names = { "-v", "--verbose" }, description = "Print all fields of every record.")
    boolean verbose;

    private final DataPipelineService pipeline;
    private final ConsolePrinter printer;

    public ReadCommand(DataPipelineService pipeline, ConsolePrinter printer) {
        this.pipeline = Objects.requireNonNull(pipeline, "pipeline must not be null");
        this.printer = Objects.requireNonNull(printer, "printer must not be null");
    }

    @Override
    public Integer call() throws IOException, StorageException {
        Path inputPath = input != null ? input : CliDefaults.defaultDataFile(format);
        Optional<String> sourceFilter = Optional.ofNullable(source).filter(s -> !s.isBlank());

        List<UnifiedRecord> records = pipeline.readRecords(inputPath, Optional.ofNullable(format), sourceFilter);

        printer.printRecords(records, inputPath, sourceFilter, verbose);
        return 0;
    }
}
