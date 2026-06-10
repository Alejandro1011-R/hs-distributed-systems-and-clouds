package com.coffeeplace.importer;

import picocli.CommandLine;

public final class PaymentImporterApplication {
    private PaymentImporterApplication() {
    }

    public static void main(String[] args) {
        int exitCode = new CommandLine(new PaymentImporterCommand()).execute(args);
        System.exit(exitCode);
    }
}

