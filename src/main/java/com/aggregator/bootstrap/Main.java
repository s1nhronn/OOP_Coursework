package com.aggregator.bootstrap;

import com.aggregator.cli.CliApplication;

public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        CliApplication app = AppAssembler.assemble();
        int exitCode = app.execute(args);
        System.exit(exitCode);
    }
}
