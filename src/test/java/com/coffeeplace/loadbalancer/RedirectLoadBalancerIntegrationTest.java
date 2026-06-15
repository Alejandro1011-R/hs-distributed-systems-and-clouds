package com.coffeeplace.loadbalancer;

import com.coffeeplace.importer.async.AsyncImportReceipt;
import com.coffeeplace.importer.async.AsyncImportStatus;
import com.coffeeplace.importer.async.AsyncPaymentImportUseCase;
import com.coffeeplace.importer.async.ImportRequestStatus;
import com.coffeeplace.importer.server.PaymentImporterHttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RedirectLoadBalancerIntegrationTest {
    private final HttpClient client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    @Test
    void distributesImportsBetweenTwoPaymentImporterInstances() throws Exception {
        AtomicInteger firstImports = new AtomicInteger();
        AtomicInteger secondImports = new AtomicInteger();

        try (PaymentImporterHttpServer first = importerServer(firstImports);
             PaymentImporterHttpServer second = importerServer(secondImports)) {
            first.start();
            second.start();
            URI firstUri = URI.create("http://localhost:" + first.port());
            URI secondUri = URI.create("http://localhost:" + second.port());
            BackendPool pool = new BackendPool(List.of(firstUri, secondUri));

            try (BackendHealthMonitor monitor = new BackendHealthMonitor(
                    pool,
                    client,
                    "/health",
                    Duration.ofSeconds(1),
                    Duration.ofSeconds(5)
            ); RedirectLoadBalancerServer loadBalancer = new RedirectLoadBalancerServer(
                    new InetSocketAddress("localhost", 0),
                    pool
            )) {
                monitor.checkAll();
                loadBalancer.start();

                followImportRedirect(loadBalancer.port());
                followImportRedirect(loadBalancer.port());
            }
        }

        assertEquals(1, firstImports.get());
        assertEquals(1, secondImports.get());
    }

    private PaymentImporterHttpServer importerServer(AtomicInteger imports) throws Exception {
        AsyncPaymentImportUseCase importer = new AsyncPaymentImportUseCase() {
            @Override
            public AsyncImportReceipt submit(byte[] csv, String sourceName, String storeId) {
                imports.incrementAndGet();
                UUID requestId = UUID.randomUUID();
                return new AsyncImportReceipt(
                        requestId,
                        ImportRequestStatus.PENDING,
                        "/api/v1/imports/" + requestId
                );
            }

            @Override
            public Optional<AsyncImportStatus> status(UUID requestId) {
                return Optional.empty();
            }
        };
        return new PaymentImporterHttpServer(
                new InetSocketAddress("localhost", 0),
                importer,
                1024
        );
    }

    private void followImportRedirect(int loadBalancerPort) throws Exception {
        byte[] csv = """
                coffee_type,price,currency,loyalty_card_id
                LATTE,3.50,EUR,card-1
                """.getBytes(StandardCharsets.UTF_8);
        HttpRequest initialRequest = importRequest(
                URI.create("http://localhost:" + loadBalancerPort + "/api/v1/imports"),
                csv
        );

        HttpResponse<String> redirect = client.send(
                initialRequest,
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(302, redirect.statusCode());

        URI backend = URI.create(redirect.headers().firstValue("Location").orElseThrow());
        HttpResponse<String> imported = client.send(
                importRequest(backend, csv),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(202, imported.statusCode());
    }

    private HttpRequest importRequest(URI uri, byte[] csv) {
        return HttpRequest.newBuilder(uri)
                .header("Store-Id", "integration-store")
                .header("Content-Type", "text/csv")
                .POST(HttpRequest.BodyPublishers.ofByteArray(csv))
                .build();
    }
}
