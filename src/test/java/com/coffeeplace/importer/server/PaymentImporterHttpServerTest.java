package com.coffeeplace.importer.server;

import com.coffeeplace.importer.PaymentImportResult;
import com.coffeeplace.importer.PaymentImportUseCase;
import com.coffeeplace.importer.csv.CsvValidationException;
import com.coffeeplace.importer.model.DeliverySummary;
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
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class PaymentImporterHttpServerTest {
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
        start((csv, sourceName, storeId) -> {
            throw new AssertionError("Health checks must not import payments");
        }, 1024);

        HttpResponse<String> response = send("GET", "/health", null, null);

        assertEquals(200, response.statusCode());
        assertEquals("UP", objectMapper.readTree(response.body()).get("status").asText());
    }

    @Test
    void importsCsvFromTheRequestBody() throws Exception {
        AtomicReference<byte[]> receivedCsv = new AtomicReference<>();
        AtomicReference<String> receivedSource = new AtomicReference<>();
        AtomicReference<String> receivedStore = new AtomicReference<>();
        PaymentImportUseCase importer = (csv, sourceName, storeId) -> {
            receivedCsv.set(csv);
            receivedSource.set(sourceName);
            receivedStore.set(storeId);
            return new PaymentImportResult(
                    "hash-1",
                    new DeliverySummary(2, 0, 0, 0, 0)
            );
        };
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

        assertEquals(200, response.statusCode());
        assertEquals("hash-1", json.get("importHash").asText());
        assertEquals(2, json.get("summary").get("created").asInt());
        assertArrayEquals(csv.getBytes(StandardCharsets.UTF_8), receivedCsv.get());
        assertEquals("closing.csv", receivedSource.get());
        assertEquals("store-1", receivedStore.get());
    }

    @Test
    void rejectsMissingStoreId() throws Exception {
        start((csv, sourceName, storeId) -> {
            throw new AssertionError("Invalid requests must not reach the importer");
        }, 1024);

        HttpResponse<String> response = send("POST", "/api/v1/imports", "content", null);

        assertEquals(400, response.statusCode());
    }

    @Test
    void returnsValidationErrorsFromTheExistingCsvValidator() throws Exception {
        start((csv, sourceName, storeId) -> {
            throw new CsvValidationException(List.of("Invalid CSV"));
        }, 1024);

        HttpResponse<String> response = send("POST", "/api/v1/imports", "invalid", "store-1");
        JsonNode json = objectMapper.readTree(response.body());

        assertEquals(422, response.statusCode());
        assertEquals("Invalid CSV", json.get("details").get(0).asText());
    }

    @Test
    void rejectsCsvBodiesOverTheConfiguredLimit() throws Exception {
        start((csv, sourceName, storeId) -> {
            throw new AssertionError("Oversized requests must not reach the importer");
        }, 4);

        HttpResponse<String> response = send("POST", "/api/v1/imports", "12345", "store-1");

        assertEquals(413, response.statusCode());
    }

    private void start(PaymentImportUseCase importer, int maxCsvBytes) throws Exception {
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
}
