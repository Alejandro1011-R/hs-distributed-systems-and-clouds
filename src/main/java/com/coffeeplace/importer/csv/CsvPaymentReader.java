package com.coffeeplace.importer.csv;

import com.coffeeplace.importer.model.PaymentRow;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

public final class CsvPaymentReader {
    private static final List<String> REQUIRED_HEADERS = List.of(
            "coffee_type",
            "price",
            "currency",
            "loyalty_card_id"
    );
    private static final Set<String> COFFEE_TYPES = Set.of(
            "ESPRESSO",
            "DOUBLE_ESPRESSO",
            "AMERICANO",
            "LATTE",
            "CAPPUCCINO",
            "FLAT_WHITE",
            "MOCHA",
            "CORTADO",
            "MACCHIATO",
            "COLD_BREW"
    );

    public List<PaymentRow> read(Path path) throws IOException, CsvValidationException {
        if (!Files.isRegularFile(path)) {
            throw new CsvValidationException(List.of("File does not exist or is not a regular file: " + path));
        }
        return read(readBytes(path));
    }

    public List<PaymentRow> read(byte[] content) throws IOException, CsvValidationException {
        List<String> errors = new ArrayList<>();
        List<PaymentRow> rows = new ArrayList<>();
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true)
                .setTrim(true)
                .get();

        try (Reader reader = new InputStreamReader(
                new ByteArrayInputStream(content),
                StandardCharsets.UTF_8
        );
             CSVParser parser = format.parse(reader)) {
            validateHeaders(parser.getHeaderNames(), errors);
            if (!errors.isEmpty()) {
                throw new CsvValidationException(errors);
            }

            for (CSVRecord record : parser) {
                int rowNumber = Math.toIntExact(record.getRecordNumber() + 1);
                PaymentRow row = parseRecord(record, rowNumber, errors);
                if (row != null) {
                    rows.add(row);
                }
            }
        }

        if (rows.isEmpty() && errors.isEmpty()) {
            errors.add("The CSV contains no payment rows.");
        }
        if (!errors.isEmpty()) {
            throw new CsvValidationException(errors);
        }
        return List.copyOf(rows);
    }

    public String sha256(Path path) throws IOException {
        return sha256(Files.readAllBytes(path));
    }

    public String sha256(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = new ByteArrayInputStream(content)) {
                byte[] buffer = new byte[8192];
                int bytesRead;
                while ((bytesRead = input.read(buffer)) != -1) {
                    digest.update(buffer, 0, bytesRead);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to hash in-memory CSV", e);
        }
    }

    public byte[] readBytes(Path path) throws IOException, CsvValidationException {
        if (!Files.isRegularFile(path)) {
            throw new CsvValidationException(List.of("File does not exist or is not a regular file: " + path));
        }
        return Files.readAllBytes(path);
    }

    private static void validateHeaders(List<String> headers, List<String> errors) {
        if (!headers.equals(REQUIRED_HEADERS)) {
            errors.add("Expected headers in this order: " + String.join(",", REQUIRED_HEADERS));
        }
    }

    private static PaymentRow parseRecord(CSVRecord record, int rowNumber, List<String> errors) {
        String coffeeType = record.get("coffee_type");
        String priceText = record.get("price");
        String currency = record.get("currency");
        String loyaltyCardId = record.get("loyalty_card_id");
        int initialErrorCount = errors.size();

        if (!COFFEE_TYPES.contains(coffeeType)) {
            errors.add("Row " + rowNumber + ": unsupported coffee_type '" + coffeeType + "'.");
        }

        BigDecimal price = null;
        try {
            price = new BigDecimal(priceText);
            if (price.signum() <= 0) {
                errors.add("Row " + rowNumber + ": price must be greater than zero.");
            } else if (price.scale() > 2) {
                errors.add("Row " + rowNumber + ": price may have at most 2 decimal places.");
            } else if (price.precision() - price.scale() > 10) {
                errors.add("Row " + rowNumber + ": price may have at most 10 integer digits.");
            }
        } catch (NumberFormatException e) {
            errors.add("Row " + rowNumber + ": price is not a valid decimal.");
        }

        if (!currency.matches("[A-Z]{3}")) {
            errors.add("Row " + rowNumber + ": currency must be three uppercase letters.");
        }
        if (loyaltyCardId.isBlank()) {
            errors.add("Row " + rowNumber + ": loyalty_card_id is required.");
        }

        if (errors.size() > initialErrorCount) {
            return null;
        }
        return new PaymentRow(rowNumber, coffeeType, price, currency, loyaltyCardId);
    }
}
