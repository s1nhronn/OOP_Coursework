package com.aggregator.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

import java.io.IOException;
import java.util.Objects;

@Command(name = "api-aggregator", mixinStandardHelpOptions = true, version = "api-aggregator 1.0.0", description = "Aggregator of open REST APIs.")
public final class CliApplication implements Runnable, AutoCloseable {

    @Spec
    CommandSpec spec;

    private final CommandLine commandLine;
    private final Runnable onClose;

    public CliApplication(FetchCommand fetchCommand, ReadCommand readCommand, SourcesCommand sourcesCommand,
            ConsolePrinter printer) {
        this(fetchCommand, readCommand, sourcesCommand, printer, () -> {
        });
    }

    public CliApplication(FetchCommand fetchCommand, ReadCommand readCommand, SourcesCommand sourcesCommand,
            ConsolePrinter printer, Runnable onClose) {
        Objects.requireNonNull(printer, "printer must not be null");
        this.onClose = Objects.requireNonNull(onClose, "onClose must not be null");
        this.commandLine = new CommandLine(this)
                .addSubcommand(fetchCommand)
                .addSubcommand(readCommand)
                .addSubcommand(sourcesCommand);
        commandLine.setCaseInsensitiveEnumValuesAllowed(true);
        commandLine.setOut(printer.outWriter());
        commandLine.setErr(printer.errWriter());
        commandLine.setExecutionExceptionHandler((exception, _, _) -> {
            printer.error(messageOf(exception));
            return exception instanceof IllegalArgumentException
                    ? CommandLine.ExitCode.USAGE
                    : CommandLine.ExitCode.SOFTWARE;
        });
    }

    public int execute(String... args) {
        return commandLine.execute(args);
    }

    @Override
    public void run() {
        spec.commandLine().usage(spec.commandLine().getOut());
    }

    @Override
    public void close() {
        onClose.run();
    }

    private static String messageOf(Exception exception) {
        String message = exception.getMessage();
        if (exception instanceof IOException) {
            return exception.getClass().getSimpleName()
                    + (message != null && !message.isBlank() ? ": " + message : "");
        }
        return message != null && !message.isBlank() ? message : exception.getClass().getSimpleName();
    }
}
