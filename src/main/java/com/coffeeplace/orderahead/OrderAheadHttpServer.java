package com.coffeeplace.orderahead;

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

public final class OrderAheadHttpServer implements AutoCloseable {
    private static final String ORDER_PATH = "/api/v1/order-ahead/orders";
    private static final String DEMO_PATH = "/api/v1/order-ahead/demo";
    private static final String HEALTH_PATH = "/health";

    private final HttpServer server;
    private final OrderAheadService service;
    private final int maxBodyBytes;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public OrderAheadHttpServer(
            InetSocketAddress address,
            OrderAheadService service,
            int maxBodyBytes
    ) throws IOException {
        this.server = HttpServer.create(address, 0);
        this.service = service;
        this.maxBodyBytes = maxBodyBytes;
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
                requireMethod(exchange, "GET");
                sendJson(exchange, 200, Map.of("status", "UP"));
                return;
            }
            if (ORDER_PATH.equals(path)) {
                handleCreate(exchange);
                return;
            }
            if (path.startsWith(ORDER_PATH + "/")) {
                handleOrderPath(exchange, path.substring((ORDER_PATH + "/").length()));
                return;
            }
            if (path.startsWith(DEMO_PATH + "/")) {
                handleDemo(exchange, path.substring((DEMO_PATH + "/").length()));
                return;
            }
            sendJson(exchange, 404, Map.of("error", "Not found"));
        } catch (MethodNotAllowedException e) {
            exchange.getResponseHeaders().set("Allow", e.allowedMethod);
            sendJson(exchange, 405, Map.of("error", "Method not allowed"));
        } catch (IllegalArgumentException e) {
            sendJson(exchange, 400, Map.of("error", e.getMessage()));
        } catch (PayloadTooLargeException e) {
            sendJson(exchange, 413, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            sendJson(exchange, 500, Map.of("error", "Order-ahead workflow failed: " + e.getMessage()));
        }
    }

    private void handleCreate(HttpExchange exchange) throws Exception {
        requireMethod(exchange, "POST");
        CreateOrderRequest request = objectMapper.readValue(readBody(exchange), CreateOrderRequest.class);
        OrderAheadReceipt receipt = service.create(request);
        exchange.getResponseHeaders().set("Location", receipt.statusUrl());
        sendJson(exchange, 202, receipt);
    }

    private void handleDemo(HttpExchange exchange, String scenarioText) throws Exception {
        requireMethod(exchange, "POST");
        DemoScenario scenario = parseScenario(scenarioText);
        OrderAheadReceipt receipt = service.createDemo(scenario);
        exchange.getResponseHeaders().set("Location", receipt.statusUrl());
        sendJson(exchange, 202, receipt);
    }

    private void handleOrderPath(HttpExchange exchange, String suffix) throws Exception {
        String[] parts = suffix.split("/");
        if (parts.length == 0 || parts[0].isBlank()) {
            sendJson(exchange, 404, Map.of("error", "Not found"));
            return;
        }
        UUID orderId = parseOrderId(parts[0]);
        if (parts.length == 1) {
            requireMethod(exchange, "GET");
            Optional<OrderAheadDetails> details = service.status(orderId);
            if (details.isEmpty()) {
                sendJson(exchange, 404, Map.of("error", "Order not found"));
                return;
            }
            sendJson(exchange, 200, details.get());
            return;
        }
        if (parts.length == 3 && parts[1].equals("signals")) {
            handleSignal(exchange, orderId, parts[2]);
            return;
        }
        sendJson(exchange, 404, Map.of("error", "Not found"));
    }

    private void handleSignal(HttpExchange exchange, UUID orderId, String signal) throws Exception {
        requireMethod(exchange, "POST");
        boolean updated = switch (signal) {
            case "barista-started" -> service.baristaStarted(orderId);
            case "drink-ready" -> {
                DrinkReadySignal body = optionalBody(exchange, DrinkReadySignal.class, new DrinkReadySignal(1));
                yield service.drinkReady(orderId, body.quantity() == null ? 1 : body.quantity());
            }
            case "collected" -> service.collected(orderId);
            case "cancel" -> service.cancel(orderId);
            case "substitution" -> {
                SubstitutionSignal body = objectMapper.readValue(readBody(exchange), SubstitutionSignal.class);
                if (body.accepted() == null) {
                    throw new IllegalArgumentException("accepted is required");
                }
                yield service.substitution(orderId, body.accepted());
            }
            default -> throw new IllegalArgumentException("Unknown signal: " + signal);
        };
        if (!updated) {
            sendJson(exchange, 404, Map.of("error", "Order not found or already terminal"));
            return;
        }
        sendJson(exchange, 202, Map.of("orderId", orderId, "signal", signal, "accepted", true));
    }

    private <T> T optionalBody(HttpExchange exchange, Class<T> type, T emptyValue) throws IOException, PayloadTooLargeException {
        byte[] body = readBody(exchange);
        if (body.length == 0 || new String(body, StandardCharsets.UTF_8).isBlank()) {
            return emptyValue;
        }
        return objectMapper.readValue(body, type);
    }

    private byte[] readBody(HttpExchange exchange) throws IOException, PayloadTooLargeException {
        String contentLength = exchange.getRequestHeaders().getFirst("Content-Length");
        if (contentLength != null) {
            try {
                if (Long.parseLong(contentLength) > maxBodyBytes) {
                    throw new PayloadTooLargeException(maxBodyBytes);
                }
            } catch (NumberFormatException ignored) {
                // The bounded read below remains authoritative.
            }
        }
        byte[] body = exchange.getRequestBody().readNBytes(maxBodyBytes + 1);
        if (body.length > maxBodyBytes) {
            throw new PayloadTooLargeException(maxBodyBytes);
        }
        return body;
    }

    private void requireMethod(HttpExchange exchange, String method) {
        if (!exchange.getRequestMethod().equals(method)) {
            throw new MethodNotAllowedException(method);
        }
    }

    private void sendJson(HttpExchange exchange, int status, Object response) throws IOException {
        byte[] body = objectMapper.writeValueAsBytes(response);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static UUID parseOrderId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid order id");
        }
    }

    private static DemoScenario parseScenario(String value) {
        try {
            return DemoScenario.valueOf(value.toUpperCase().replace('-', '_'));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown demo scenario: " + value);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private record DrinkReadySignal(Integer quantity) {
    }

    private record SubstitutionSignal(Boolean accepted) {
    }

    private static final class MethodNotAllowedException extends RuntimeException {
        private final String allowedMethod;

        private MethodNotAllowedException(String allowedMethod) {
            this.allowedMethod = allowedMethod;
        }
    }

    private static final class PayloadTooLargeException extends Exception {
        private PayloadTooLargeException(int maxBodyBytes) {
            super("Request body exceeds the " + maxBodyBytes + " byte limit");
        }
    }
}
