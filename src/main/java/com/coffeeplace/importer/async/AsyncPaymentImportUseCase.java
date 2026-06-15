package com.coffeeplace.importer.async;

import com.coffeeplace.importer.csv.CsvValidationException;

import java.util.Optional;
import java.util.UUID;

public interface AsyncPaymentImportUseCase {
    AsyncImportReceipt submit(byte[] csv, String sourceName, String storeId)
            throws Exception, CsvValidationException;

    Optional<AsyncImportStatus> status(UUID requestId) throws Exception;
}
