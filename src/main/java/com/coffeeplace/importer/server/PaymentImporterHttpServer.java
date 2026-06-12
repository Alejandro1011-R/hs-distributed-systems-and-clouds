package com.coffeeplace.importer.server;

import com.coffeeplace.importer.PaymentImportResult;
import com.coffeeplace.importer.PaymentImportUseCase;
import com.coffeeplace.importer.csv.CsvValidationException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.Executors;

public final class PaymentImporterHttpServer implements AutoCloseable {
    private static final String IMPORT_PATH = "/api/v1/imports";
    private static final String HEALTH_PATH = "/health";

    private final HttpServer server;
    private final PaymentImportUseCase importer;
    private final int maxCsvBytes;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public PaymentImporterHttpServer(
            InetSocketAddress address,
            PaymentImportUseCase importer,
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
            if (IMPORT_PATH.equals(path)) {
                if (!exchange.getRequestMethod().equals("POST")) {
                    methodNotAllowed(exchange, "POST");
                    return;
                }
                importCsv(exchange);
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
        PaymentImportResult result = importer.importPayments(csv, sourceName, storeId);
        int status = result.summary().hasFailures() ? 502 : 200;
        sendJson(exchange, status, result);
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
