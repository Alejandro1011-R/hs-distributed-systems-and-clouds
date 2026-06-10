package com.coffeeplace.importer.delivery;

import com.coffeeplace.importer.model.DeliveryStatus;
import com.coffeeplace.importer.model.LedgerPayment;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HttpPaymentGatewayTest {
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsExpectedHeadersAndClassifiesCreatedResponse() throws Exception {
        AtomicReference<String> storeId = new AtomicReference<>();
        AtomicReference<String> idempotencyKey = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/api/v1/payments", exchange -> {
            storeId.set(exchange.getRequestHeaders().getFirst("Store-Id"));
            idempotencyKey.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            byte[] body = "{\"paymentId\":\"remote-1\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(201, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        HttpPaymentGateway gateway = new HttpPaymentGateway(
                HttpClient.newHttpClient(),
                URI.create("http://localhost:" + server.getAddress().getPort()),
                Duration.ofSeconds(2)
        );

        DeliveryResult result = gateway.send(payment());

        assertEquals(DeliveryResult.Kind.CREATED, result.kind());
        assertEquals("remote-1", result.remotePaymentId());
        assertEquals("store-1", storeId.get());
        assertEquals("stable-key", idempotencyKey.get());
    }

    private LedgerPayment payment() {
        return new LedgerPayment(
                1,
                "hash",
                2,
                "store-1",
                "stable-key",
                "LATTE",
                new BigDecimal("3.50"),
                "EUR",
                "card-1",
                DeliveryStatus.PENDING
        );
    }
}

