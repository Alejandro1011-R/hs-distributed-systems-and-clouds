package com.coffeeplace.importer;

import com.coffeeplace.importer.csv.CsvPaymentReader;
import com.coffeeplace.importer.csv.CsvValidationException;
import com.coffeeplace.importer.delivery.HttpPaymentGateway;
import com.coffeeplace.importer.delivery.PaymentDeliveryService;
import com.coffeeplace.importer.delivery.RetryPolicy;
import com.coffeeplace.importer.ledger.PaymentLedger;
import com.coffeeplace.importer.model.DeliverySummary;
import com.coffeeplace.importer.model.PaymentRow;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

public final class PaymentImportService implements PaymentImportUseCase {
    private final Path database;
    private final CsvPaymentReader reader;
    private final HttpPaymentGateway gateway;
    private final int maxAttempts;

    public PaymentImportService(
            URI centralSystemUrl,
            Path database,
            int maxAttempts,
            Duration requestTimeout
    ) {
        this.database = database;
        this.maxAttempts = maxAttempts;
        this.reader = new CsvPaymentReader();
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(requestTimeout)
                .build();
        this.gateway = new HttpPaymentGateway(client, centralSystemUrl, requestTimeout);
    }

    @Override
    public synchronized PaymentImportResult importPayments(
            byte[] csv,
            String sourceName,
            String storeId
    ) throws Exception, CsvValidationException {
        List<PaymentRow> rows = reader.read(csv);
        String importHash = reader.sha256(csv);
        RetryPolicy retryPolicy = new RetryPolicy(
                maxAttempts,
                Duration.ofSeconds(1),
                Duration.ofSeconds(8),
                Thread::sleep
        );

        try (PaymentLedger ledger = new PaymentLedger(database)) {
            ledger.initialize();
            ledger.importRows(importHash, sourceName, storeId, rows);
            PaymentDeliveryService deliveryService = new PaymentDeliveryService(
                    ledger,
                    gateway,
                    retryPolicy
            );
            DeliverySummary summary = deliveryService.deliverPending(importHash, storeId);
            return new PaymentImportResult(importHash, summary);
        }
    }
}
