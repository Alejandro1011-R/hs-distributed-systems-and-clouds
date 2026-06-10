package com.coffeeplace.importer.delivery;

import com.coffeeplace.importer.model.LedgerPayment;

public interface PaymentGateway {
    DeliveryResult send(LedgerPayment payment);
}

