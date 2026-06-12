package com.coffeeplace.importer.server;

import com.coffeeplace.importer.PaymentImportService;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;

@Command(
        name = "payment-importer server",
        mixinStandardHelpOptions = true,
        description = "Runs the CSV payment importer as an HTTP service."
)
public final class PaymentImporterServerCommand implements Callable<Integer> {
    @Option(names = "--url", required = true, description = "Central System base URL.")
    private URI centralSystemUrl;

    @Option(names = "--host", defaultValue = "0.0.0.0", description = "Address to bind.")
    private String host;

    @Option(names = "--port", defaultValue = "8080", description = "Port to listen on.")
    private int port;

    @Option(names = "--database", description = "SQLite ledger path.")
    private Path database;

    @Option(names = "--max-attempts", defaultValue = "5")
    private int maxAttempts;

    @Option(names = "--timeout-seconds", defaultValue = "5")
    private int timeoutSeconds;

    @Option(names = "--max-csv-bytes", defaultValue = "10485760")
    private int maxCsvBytes;

    @Override
    public Integer call() throws Exception {
        if (port < 0 || port > 65_535
                || maxAttempts < 1
                || timeoutSeconds < 1
                || maxCsvBytes < 1) {
            System.err.println("Port, retry, timeout, and CSV size values must be valid.");
            return 2;
        }

        Path ledgerPath = database != null
                ? database
                : Path.of(".payment-importer-" + port + ".db");
        PaymentImportService importer = new PaymentImportService(
                centralSystemUrl,
                ledgerPath,
                maxAttempts,
                Duration.ofSeconds(timeoutSeconds)
        );

        try (PaymentImporterHttpServer server = new PaymentImporterHttpServer(
                new InetSocketAddress(host, port),
                importer,
                maxCsvBytes
        )) {
            server.start();
            System.out.printf(
                    "Payment importer listening on http://%s:%d (Central System: %s)%n",
                    host,
                    server.port(),
                    centralSystemUrl
            );
            Runtime.getRuntime().addShutdownHook(new Thread(server::close));
            new CountDownLatch(1).await();
        }
        return 0;
    }
}
