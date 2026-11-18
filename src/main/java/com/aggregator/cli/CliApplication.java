package com.aggregator.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

import java.util.Objects;

@Command(name = "api-aggregator", mixinStandardHelpOptions = true, version = "api-aggregator 1.0.0", description = "Multithreaded aggregator of open REST APIs.")
public final class CliApplication implements Runnable {

    @Spec
    CommandSpec spec;

    private final CommandLine commandLine;

    public CliApplication(FetchCommand fetchCommand, ReadCommand readCommand, SourcesCommand sourcesCommand,
            ConsolePrinter printer) {
        Objects.requireNonNull(printer, "printer must not be null");
        this.commandLine = new CommandLine(this)
                .addSubcommand(fetchCommand)
                .addSubcommand(readCommand)
                .addSubcommand(sourcesCommand);
        commandLine.setCaseInsensitiveEnumValuesAllowed(true);
        commandLine.setOut(printer.outWriter());
        commandLine.setErr(printer.errWriter());
        commandLine.setExecutionExceptionHandler((exception, cmd, parseResult) -> {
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

    private static String messageOf(Exception exception) {
        String message = exception.getMessage();
        return message != null ? message : exception.getClass().getSimpleName();
    }
}
