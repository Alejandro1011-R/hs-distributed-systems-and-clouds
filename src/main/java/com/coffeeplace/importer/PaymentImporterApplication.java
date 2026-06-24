package com.coffeeplace.importer;

import com.coffeeplace.importer.server.PaymentImporterServerCommand;
import com.coffeeplace.orderahead.OrderAheadServerCommand;
import picocli.CommandLine;

import java.util.Arrays;

public final class PaymentImporterApplication {
    private PaymentImporterApplication() {
    }

    public static void main(String[] args) {
        int exitCode;
        if (args.length > 0 && args[0].equals("server")) {
            exitCode = new CommandLine(new PaymentImporterServerCommand())
                    .execute(Arrays.copyOfRange(args, 1, args.length));
        } else if (args.length > 0 && args[0].equals("order-ahead")) {
            exitCode = new CommandLine(new OrderAheadServerCommand())
                    .execute(Arrays.copyOfRange(args, 1, args.length));
        } else {
            exitCode = new CommandLine(new PaymentImporterCommand()).execute(args);
        }
        System.exit(exitCode);
    }
}
