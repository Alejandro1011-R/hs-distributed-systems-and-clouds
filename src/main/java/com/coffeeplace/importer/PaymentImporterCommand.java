package com.coffeeplace.importer;

import com.coffeeplace.importer.csv.CsvPaymentReader;
import com.coffeeplace.importer.csv.CsvValidationException;
import com.coffeeplace.importer.delivery.HttpPaymentGateway;
import com.coffeeplace.importer.delivery.PaymentDeliveryService;
import com.coffeeplace.importer.delivery.RetryPolicy;
import com.coffeeplace.importer.ledger.PaymentLedger;
import com.coffeeplace.importer.model.DeliverySummary;
import com.coffeeplace.importer.model.PaymentRow;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;

@Command(
        name = "payment-importer",
        mixinStandardHelpOptions = true,
        description = "Reliably sends coffee payments from a CSV file to the Central System."
)
public final class PaymentImporterCommand implements Callable<Integer> {
    @Option(names = "--file", required = true, description = "CSV file containing the payments.")
    private Path csvFile;

    @Option(names = "--store-id", required = true, description = "Store-Id sent to the Central System.")
    private String storeId;

    @Option(names = "--url", required = true, description = "Central System base URL.")
    private URI baseUrl;

    @Option(
            names = "--database",
            defaultValue = ".payment-importer.db",
            description = "SQLite ledger path (default: ${DEFAULT-VALUE})."
    )
    private Path database;

    @Option(
            names = "--max-attempts",
            defaultValue = "5",
            description = "Maximum attempts per payment in one execution (default: ${DEFAULT-VALUE})."
    )
    private int maxAttempts;

    @Option(
            names = "--timeout-seconds",
            defaultValue = "5",
            description = "HTTP request timeout in seconds (default: ${DEFAULT-VALUE})."
    )
    private int timeoutSeconds;

    @Override
    public Integer call() {
        if (storeId == null || storeId.isBlank()) {
            System.err.println("--store-id must not be blank.");
            return 2;
        }
        if (maxAttempts < 1 || timeoutSeconds < 1) {
            System.err.println("--max-attempts and --timeout-seconds must be positive.");
            return 2;
        }

        try {
            CsvPaymentReader reader = new CsvPaymentReader();
            List<PaymentRow> rows = reader.read(csvFile);
            String importHash = reader.sha256(csvFile);

            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(timeoutSeconds))
                    .build();
            HttpPaymentGateway gateway = new HttpPaymentGateway(
                    client,
                    baseUrl,
                    Duration.ofSeconds(timeoutSeconds)
            );
            RetryPolicy retryPolicy = new RetryPolicy(
                    maxAttempts,
                    Duration.ofSeconds(1),
                    Duration.ofSeconds(8),
                    Thread::sleep
            );

            try (PaymentLedger ledger = new PaymentLedger(database)) {
                ledger.initialize();
                ledger.importRows(importHash, csvFile.getFileName().toString(), storeId, rows);

                PaymentDeliveryService service = new PaymentDeliveryService(ledger, gateway, retryPolicy);
                DeliverySummary summary = service.deliverPending(importHash, storeId);
                printSummary(summary);
                return summary.hasFailures() ? 1 : 0;
            }
        } catch (CsvValidationException e) {
            System.err.println("CSV validation failed:");
            e.errors().forEach(error -> System.err.println("  - " + error));
            return 2;
        } catch (Exception e) {
            System.err.println("Import failed: " + e.getMessage());
            return 1;
        }
    }

    private static void printSummary(DeliverySummary summary) {
        System.out.println();
        System.out.println("Import summary");
        System.out.println("  Created:           " + summary.created());
        System.out.println("  Already processed: " + summary.alreadyProcessed());
        System.out.println("  Previously sent:   " + summary.previouslySent());
        System.out.println("  Permanent failures:" + " " + summary.permanentFailures());
        System.out.println("  Pending retries:   " + summary.pendingRetries());
    }
}
