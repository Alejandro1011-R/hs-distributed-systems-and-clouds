package com.coffeeplace.importer.csv;

import com.coffeeplace.importer.model.PaymentRow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CsvPaymentReaderTest {
    @TempDir
    Path tempDir;

    private final CsvPaymentReader reader = new CsvPaymentReader();

    @Test
    void readsValidCsv() throws Exception {
        Path csv = write("""
                coffee_type,price,currency,loyalty_card_id
                LATTE,3.50,EUR,card-123
                ESPRESSO,2.20,EUR,card-456
                """);

        List<PaymentRow> rows = reader.read(csv);

        assertEquals(2, rows.size());
        assertEquals(2, rows.getFirst().rowNumber());
        assertEquals("LATTE", rows.getFirst().coffeeType());
    }

    @Test
    void rejectsAllInvalidRowsBeforeDelivery() throws Exception {
        Path csv = write("""
                coffee_type,price,currency,loyalty_card_id
                TEA,-1.00,euro,
                LATTE,3.555,EUR,card-2
                """);

        CsvValidationException exception = assertThrows(
                CsvValidationException.class,
                () -> reader.read(csv)
        );

        assertTrue(exception.errors().size() >= 4);
    }

    @Test
    void hashIsStableForUnchangedFile() throws Exception {
        Path csv = write("""
                coffee_type,price,currency,loyalty_card_id
                LATTE,3.50,EUR,card-123
                """);

        assertEquals(reader.sha256(csv), reader.sha256(csv));
    }

    private Path write(String content) throws Exception {
        Path path = tempDir.resolve("payments.csv");
        Files.writeString(path, content);
        return path;
    }
}

