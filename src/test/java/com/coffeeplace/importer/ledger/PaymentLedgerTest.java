package com.coffeeplace.importer.ledger;

import com.coffeeplace.importer.model.PaymentRow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PaymentLedgerTest {
    @TempDir
    Path tempDir;

    @Test
    void reimportingTheSameFileReusesTheIdempotencyKey() throws Exception {
        Path database = tempDir.resolve("ledger.db");
        PaymentRow row = new PaymentRow(2, "LATTE", new BigDecimal("3.50"), "EUR", "card-1");
        String firstKey;

        try (PaymentLedger ledger = new PaymentLedger(database)) {
            ledger.initialize();
            ledger.importRows("same-hash", "payments.csv", "store-1", List.of(row));
            firstKey = ledger.findPending("same-hash", "store-1").getFirst().idempotencyKey();
        }

        try (PaymentLedger ledger = new PaymentLedger(database)) {
            ledger.initialize();
            ledger.importRows("same-hash", "payments.csv", "store-1", List.of(row));

            assertEquals(1, ledger.findPending("same-hash", "store-1").size());
            assertEquals(
                    firstKey,
                    ledger.findPending("same-hash", "store-1").getFirst().idempotencyKey()
            );
        }
    }

    @Test
    void identicalRowsRemainSeparatePayments() throws Exception {
        Path database = tempDir.resolve("ledger.db");
        List<PaymentRow> rows = List.of(
                new PaymentRow(2, "LATTE", new BigDecimal("3.50"), "EUR", "card-1"),
                new PaymentRow(3, "LATTE", new BigDecimal("3.50"), "EUR", "card-1")
        );

        try (PaymentLedger ledger = new PaymentLedger(database)) {
            ledger.initialize();
            ledger.importRows("hash", "payments.csv", "store-1", rows);

            assertEquals(2, ledger.findPending("hash", "store-1").size());
        }
    }

    @Test
    void sameFileImportedByTwoStoresIsKeptSeparate() throws Exception {
        Path database = tempDir.resolve("ledger.db");
        PaymentRow row = new PaymentRow(2, "LATTE", new BigDecimal("3.50"), "EUR", "card-1");

        try (PaymentLedger ledger = new PaymentLedger(database)) {
            ledger.initialize();
            ledger.importRows("hash", "payments.csv", "store-1", List.of(row));
            ledger.importRows("hash", "payments.csv", "store-2", List.of(row));

            assertEquals(1, ledger.findPending("hash", "store-1").size());
            assertEquals(1, ledger.findPending("hash", "store-2").size());
        }
    }

    @Test
    void sameImportUsesTheSameIdempotencyKeyAcrossApplicationInstances() throws Exception {
        PaymentRow row = new PaymentRow(2, "LATTE", new BigDecimal("3.50"), "EUR", "card-1");
        String firstKey;
        String secondKey;

        try (PaymentLedger firstLedger = new PaymentLedger(tempDir.resolve("instance-1.db"))) {
            firstLedger.initialize();
            firstLedger.importRows("same-hash", "payments.csv", "store-1", List.of(row));
            firstKey = firstLedger.findPending("same-hash", "store-1").getFirst().idempotencyKey();
        }

        try (PaymentLedger secondLedger = new PaymentLedger(tempDir.resolve("instance-2.db"))) {
            secondLedger.initialize();
            secondLedger.importRows("same-hash", "payments.csv", "store-1", List.of(row));
            secondKey = secondLedger.findPending("same-hash", "store-1").getFirst().idempotencyKey();
        }

        assertEquals(firstKey, secondKey);
    }
}
