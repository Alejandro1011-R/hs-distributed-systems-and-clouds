package com.coffeeplace.importer;

import com.coffeeplace.importer.csv.CsvValidationException;

public interface PaymentImportUseCase {
    PaymentImportResult importPayments(byte[] csv, String sourceName, String storeId)
            throws Exception, CsvValidationException;
}
