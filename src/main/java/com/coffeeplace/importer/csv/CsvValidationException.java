package com.coffeeplace.importer.csv;

import java.util.List;

public final class CsvValidationException extends Exception {
    private final List<String> errors;

    public CsvValidationException(List<String> errors) {
        super(String.join("; ", errors));
        this.errors = List.copyOf(errors);
    }

    public List<String> errors() {
        return errors;
    }
}

