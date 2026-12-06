package com.aggregator.cli;

import com.aggregator.aggregator.DataPipelineService;
import com.aggregator.model.FetchAndSaveReport;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.StorageFormat;
import com.aggregator.model.WriteMode;
import com.aggregator.storage.StorageException;
import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;

@Command(name = "fetch", mixinStandardHelpOptions = true, description = "Poll the selected APIs and save the records to a file.")
public final class FetchCommand implements Callable<Integer> {

    static final class SourceSelection {
        @Option(names = "--sources", split = ",", paramLabel = "NAME", description = "Comma-separated list of sources, e.g. open-meteo,hacker-news.")
        List<String> names;

        @Option(names = "--all", description = "Poll all registered sources.")
        boolean all;
    }

    @ArgGroup(multiplicity = "1")
    SourceSelection selection;

    @Option(names = "--format", paramLabel = "FORMAT", description = "Output format: ${COMPLETION-CANDIDATES}. "
            + "If omitted, it is taken from the --output extension (.json/.csv); default: json.")
    StorageFormat format;

    @Option(names = "--mode", paramLabel = "MODE", defaultValue = "OVERWRITE", description = "Write mode: ${COMPLETION-CANDIDATES} (default: overwrite).")
    WriteMode mode;

    @Option(names = "--output", paramLabel = "PATH", description = "Output file (default: data/result.json or data/result.csv).")
    Path output;

    @Option(names = "--limit", paramLabel = "N", defaultValue = "5", description = "Maximum number of records per source, 1.."
            + FetchOptions.MAX_LIMIT + " (default: 5).")
    int limit;

    private final DataPipelineService pipeline;
    private final ConsolePrinter printer;

    public FetchCommand(DataPipelineService pipeline, ConsolePrinter printer) {
        this.pipeline = Objects.requireNonNull(pipeline, "pipeline must not be null");
        this.printer = Objects.requireNonNull(printer, "printer must not be null");
    }

    @Override
    public Integer call() throws IOException, StorageException, InterruptedException {
        FetchOptions options = new FetchOptions(limit);
        Path outputPath = output != null ? output : CliDefaults.defaultDataFile(format);
        List<String> names = selection.names != null ? selection.names : List.of();

        FetchAndSaveReport report = pipeline.fetchAndSave(
                names, selection.all, Optional.ofNullable(format), mode, outputPath, options);

        printer.printFetchReport(report);
        return report.saved() ? 0 : 1;
    }
}
