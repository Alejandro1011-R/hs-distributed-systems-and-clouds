package com.coffeeplace.importer.async;

import com.coffeeplace.importer.csv.CsvPaymentReader;
import com.coffeeplace.importer.csv.CsvValidationException;
import com.coffeeplace.importer.model.PaymentRow;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class AsyncPaymentImportService implements AsyncPaymentImportUseCase {
    private final AsyncImportRepository repository;
    private final CsvPaymentReader reader;

    public AsyncPaymentImportService(AsyncImportRepository repository) {
        this.repository = repository;
        this.reader = new CsvPaymentReader();
    }

    @Override
    public AsyncImportReceipt submit(
            byte[] csv,
            String sourceName,
            String storeId
    ) throws Exception, CsvValidationException {
        List<PaymentRow> rows = reader.read(csv);
        String importHash = reader.sha256(csv);
        UUID requestId = UUID.randomUUID();
        repository.createImport(requestId, importHash, sourceName, storeId, rows);
        return new AsyncImportReceipt(
                requestId,
                ImportRequestStatus.PENDING,
                "/api/v1/imports/" + requestId
        );
    }

    @Override
    public Optional<AsyncImportStatus> status(UUID requestId) throws Exception {
        return repository.findStatus(requestId);
    }
}
