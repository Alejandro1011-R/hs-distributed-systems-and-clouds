package com.coffeeplace.importer.server;

import com.coffeeplace.importer.async.AsyncImportReceipt;
import com.coffeeplace.importer.async.AsyncImportStatus;
import com.coffeeplace.importer.async.AsyncPaymentImportUseCase;
import com.coffeeplace.importer.csv.CsvValidationException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;

public final class PaymentImporterHttpServer implements AutoCloseable {
    private static final String IMPORT_PATH = "/api/v1/imports";
    private static final String HEALTH_PATH = "/health";

    private final HttpServer server;
    private final AsyncPaymentImportUseCase importer;
    private final int maxCsvBytes;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public PaymentImporterHttpServer(
            InetSocketAddress address,
            AsyncPaymentImportUseCase importer,
            int maxCsvBytes
    ) throws IOException {
        this.server = HttpServer.create(address, 0);
        this.importer = importer;
        this.maxCsvBytes = maxCsvBytes;
        this.server.createContext("/", this::handle);
        this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    }

    public void start() {
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            if (HEALTH_PATH.equals(path)) {
                if (!exchange.getRequestMethod().equals("GET")) {
                    methodNotAllowed(exchange, "GET");
                    return;
                }
                sendJson(exchange, 200, Map.of("status", "UP"));
                return;
            }
            if (path.equals(IMPORT_PATH)) {
                handleImports(exchange);
                return;
            }
            if (path.startsWith(IMPORT_PATH + "/")) {
                handleImportStatus(exchange, path);
                return;
            }
            sendJson(exchange, 404, Map.of("error", "Not found"));
        } catch (PayloadTooLargeException e) {
            sendJson(exchange, 413, Map.of("error", e.getMessage()));
        } catch (CsvValidationException e) {
            sendJson(exchange, 422, Map.of(
                    "error", "CSV validation failed",
                    "details", e.errors()
            ));
        } catch (Exception e) {
            sendJson(exchange, 500, Map.of("error", "Import failed: " + e.getMessage()));
        }
    }

    private void importCsv(HttpExchange exchange) throws Exception {
        String storeId = exchange.getRequestHeaders().getFirst("Store-Id");
        if (storeId == null || storeId.isBlank()) {
            sendJson(exchange, 400, Map.of("error", "Store-Id header is required"));
            return;
        }

        String sourceName = exchange.getRequestHeaders().getFirst("X-File-Name");
        if (sourceName == null || sourceName.isBlank()) {
            sourceName = "payments.csv";
        }

        byte[] csv = readBody(exchange);
        AsyncImportReceipt receipt = importer.submit(csv, sourceName, storeId);
        exchange.getResponseHeaders().set("Location", receipt.statusUrl());
        sendJson(exchange, 202, receipt);
    }

    private void handleImports(HttpExchange exchange) throws Exception {
        if (!exchange.getRequestMethod().equals("POST")) {
            methodNotAllowed(exchange, "POST");
            return;
        }
        importCsv(exchange);
    }

    private void handleImportStatus(HttpExchange exchange, String path) throws Exception {
        if (!exchange.getRequestMethod().equals("GET")) {
            methodNotAllowed(exchange, "GET");
            return;
        }
        String idText = path.substring((IMPORT_PATH + "/").length());
        if (idText.isBlank() || idText.contains("/")) {
            sendJson(exchange, 404, Map.of("error", "Not found"));
            return;
        }

        UUID requestId;
        try {
            requestId = UUID.fromString(idText);
        } catch (IllegalArgumentException e) {
            sendJson(exchange, 400, Map.of("error", "Invalid request id"));
            return;
        }

        Optional<AsyncImportStatus> status = importer.status(requestId);
        if (status.isEmpty()) {
            sendJson(exchange, 404, Map.of("error", "Import request not found"));
            return;
        }
        sendJson(exchange, 200, status.get());
    }

    private byte[] readBody(HttpExchange exchange) throws IOException, PayloadTooLargeException {
        String contentLength = exchange.getRequestHeaders().getFirst("Content-Length");
        if (contentLength != null) {
            try {
                if (Long.parseLong(contentLength) > maxCsvBytes) {
                    throw new PayloadTooLargeException(maxCsvBytes);
                }
            } catch (NumberFormatException ignored) {
                // The bounded read below remains authoritative.
            }
        }

        byte[] body = exchange.getRequestBody().readNBytes(maxCsvBytes + 1);
        if (body.length > maxCsvBytes) {
            throw new PayloadTooLargeException(maxCsvBytes);
        }
        return body;
    }

    private void methodNotAllowed(HttpExchange exchange, String allowedMethod) throws IOException {
        exchange.getResponseHeaders().set("Allow", allowedMethod);
        sendJson(exchange, 405, Map.of("error", "Method not allowed"));
    }

    private void sendJson(HttpExchange exchange, int status, Object response) throws IOException {
        byte[] body = objectMapper.writeValueAsBytes(response);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private static final class PayloadTooLargeException extends Exception {
        private PayloadTooLargeException(int maxCsvBytes) {
            super("CSV body exceeds the " + maxCsvBytes + " byte limit");
        }
    }
}
