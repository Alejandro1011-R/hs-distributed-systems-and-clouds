package com.coffeeplace.importer.server;

import com.coffeeplace.importer.async.AsyncImportReceipt;
import com.coffeeplace.importer.async.AsyncImportStatus;
import com.coffeeplace.importer.async.AsyncPaymentImportUseCase;
import com.coffeeplace.importer.async.ImportRequestStatus;
import com.coffeeplace.importer.csv.CsvValidationException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class PaymentImporterHttpServerTest {
    private static final UUID REQUEST_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private PaymentImporterHttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.close();
        }
    }

    @Test
    void reportsHealthyWithoutCallingTheImporter() throws Exception {
        start(importer((csv, sourceName, storeId) -> {
            throw new AssertionError("Health checks must not import payments");
        }), 1024);

        HttpResponse<String> response = send("GET", "/health", null, null);

        assertEquals(200, response.statusCode());
        assertEquals("UP", objectMapper.readTree(response.body()).get("status").asText());
    }

    @Test
    void importsCsvFromTheRequestBody() throws Exception {
        AtomicReference<byte[]> receivedCsv = new AtomicReference<>();
        AtomicReference<String> receivedSource = new AtomicReference<>();
        AtomicReference<String> receivedStore = new AtomicReference<>();
        AsyncPaymentImportUseCase importer = importer((csv, sourceName, storeId) -> {
            receivedCsv.set(csv);
            receivedSource.set(sourceName);
            receivedStore.set(storeId);
            return new AsyncImportReceipt(
                    REQUEST_ID,
                    ImportRequestStatus.PENDING,
                    "/api/v1/imports/" + REQUEST_ID
            );
        });
        start(importer, 1024);
        String csv = """
                coffee_type,price,currency,loyalty_card_id
                LATTE,3.50,EUR,card-1
                """;

        HttpRequest request = HttpRequest.newBuilder(endpoint("/api/v1/imports"))
                .header("Store-Id", "store-1")
                .header("X-File-Name", "closing.csv")
                .header("Content-Type", "text/csv")
                .POST(HttpRequest.BodyPublishers.ofString(csv))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        JsonNode json = objectMapper.readTree(response.body());

        assertEquals(202, response.statusCode());
        assertEquals(REQUEST_ID.toString(), json.get("requestId").asText());
        assertEquals("PENDING", json.get("status").asText());
        assertEquals(
                "/api/v1/imports/" + REQUEST_ID,
                response.headers().firstValue("Location").orElseThrow()
        );
        assertArrayEquals(csv.getBytes(StandardCharsets.UTF_8), receivedCsv.get());
        assertEquals("closing.csv", receivedSource.get());
        assertEquals("store-1", receivedStore.get());
    }

    @Test
    void rejectsMissingStoreId() throws Exception {
        start(importer((csv, sourceName, storeId) -> {
            throw new AssertionError("Invalid requests must not reach the importer");
        }), 1024);

        HttpResponse<String> response = send("POST", "/api/v1/imports", "content", null);

        assertEquals(400, response.statusCode());
    }

    @Test
    void returnsValidationErrorsFromTheExistingCsvValidator() throws Exception {
        start(importer((csv, sourceName, storeId) -> {
            throw new CsvValidationException(List.of("Invalid CSV"));
        }), 1024);

        HttpResponse<String> response = send("POST", "/api/v1/imports", "invalid", "store-1");
        JsonNode json = objectMapper.readTree(response.body());

        assertEquals(422, response.statusCode());
        assertEquals("Invalid CSV", json.get("details").get(0).asText());
    }

    @Test
    void rejectsCsvBodiesOverTheConfiguredLimit() throws Exception {
        start(importer((csv, sourceName, storeId) -> {
            throw new AssertionError("Oversized requests must not reach the importer");
        }), 4);

        HttpResponse<String> response = send("POST", "/api/v1/imports", "12345", "store-1");

        assertEquals(413, response.statusCode());
    }

    @Test
    void returnsImportStatusByRequestId() throws Exception {
        AsyncImportStatus status = new AsyncImportStatus(
                REQUEST_ID,
                ImportRequestStatus.DONE,
                2,
                2,
                0,
                Instant.parse("2026-06-12T10:00:00Z"),
                Instant.parse("2026-06-12T10:01:00Z"),
                null
        );
        AsyncPaymentImportUseCase importer = new AsyncPaymentImportUseCase() {
            @Override
            public AsyncImportReceipt submit(byte[] csv, String sourceName, String storeId) {
                throw new AssertionError("Status requests must not submit imports");
            }

            @Override
            public Optional<AsyncImportStatus> status(UUID requestId) {
                return requestId.equals(REQUEST_ID) ? Optional.of(status) : Optional.empty();
            }
        };
        start(importer, 1024);

        HttpResponse<String> response = send(
                "GET",
                "/api/v1/imports/" + REQUEST_ID,
                null,
                null
        );
        JsonNode json = objectMapper.readTree(response.body());

        assertEquals(200, response.statusCode());
        assertEquals("DONE", json.get("status").asText());
        assertEquals(2, json.get("processedPayments").asInt());
        assertEquals("2026-06-12T10:00:00Z", json.get("createdAt").asText());
    }

    private void start(AsyncPaymentImportUseCase importer, int maxCsvBytes) throws Exception {
        server = new PaymentImporterHttpServer(
                new InetSocketAddress("localhost", 0),
                importer,
                maxCsvBytes
        );
        server.start();
    }

    private HttpResponse<String> send(
            String method,
            String path,
            String body,
            String storeId
    ) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint(path));
        if (storeId != null) {
            builder.header("Store-Id", storeId);
        }
        if (method.equals("POST")) {
            builder.POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
        } else {
            builder.GET();
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI endpoint(String path) {
        return URI.create("http://localhost:" + server.port() + path);
    }

    private AsyncPaymentImportUseCase importer(SubmitHandler submitHandler) {
        return new AsyncPaymentImportUseCase() {
            @Override
            public AsyncImportReceipt submit(byte[] csv, String sourceName, String storeId)
                    throws Exception, CsvValidationException {
                return submitHandler.submit(csv, sourceName, storeId);
            }

            @Override
            public Optional<AsyncImportStatus> status(UUID requestId) {
                return Optional.empty();
            }
        };
    }

    @FunctionalInterface
    private interface SubmitHandler {
        AsyncImportReceipt submit(byte[] csv, String sourceName, String storeId)
                throws Exception, CsvValidationException;
    }
}
