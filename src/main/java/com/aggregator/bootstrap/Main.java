package com.aggregator.bootstrap;

import com.aggregator.cli.CliApplication;

public final class Main {
    static void main(String[] args) {
        try (CliApplication app = AppAssembler.assemble()) {
            app.execute(args);
        }
    }
}
