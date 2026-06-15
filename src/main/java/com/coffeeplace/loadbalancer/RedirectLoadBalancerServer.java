package com.coffeeplace.loadbalancer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;

public final class RedirectLoadBalancerServer implements AutoCloseable {
    private static final String HEALTH_ENDPOINT = "/lb/health";
    private static final String BACKENDS_ENDPOINT = "/lb/backends";

    private final BackendPool pool;
    private final HttpServer server;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public RedirectLoadBalancerServer(InetSocketAddress address, BackendPool pool) throws IOException {
        this.pool = pool;
        this.server = HttpServer.create(address, 0);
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
        String path = exchange.getRequestURI().getPath();
        if (HEALTH_ENDPOINT.equals(path)) {
            handleBalancerHealth(exchange);
            return;
        }
        if (BACKENDS_ENDPOINT.equals(path)) {
            sendJson(exchange, 200, Map.of("backends", pool.statuses()));
            return;
        }

        URI backend = pool.select();
        if (backend == null) {
            sendJson(exchange, 503, Map.of("error", "No healthy backend is available"));
            return;
        }

        URI location = redirectUri(backend, exchange.getRequestURI());
        byte[] body = ("Redirecting to " + location).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Location", location.toASCIIString());
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        exchange.sendResponseHeaders(302, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private void handleBalancerHealth(HttpExchange exchange) throws IOException {
        boolean healthy = pool.hasHealthyBackend();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", healthy ? "UP" : "DOWN");
        response.put("backends", pool.statuses());
        sendJson(exchange, healthy ? 200 : 503, response);
    }

    private void sendJson(HttpExchange exchange, int status, Object response) throws IOException {
        byte[] body = objectMapper.writeValueAsBytes(response);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static URI redirectUri(URI backend, URI requestUri) {
        StringBuilder target = new StringBuilder(backend.toASCIIString());
        String path = requestUri.getRawPath();
        target.append(path == null || path.isEmpty() ? "/" : path);
        if (requestUri.getRawQuery() != null) {
            target.append('?').append(requestUri.getRawQuery());
        }
        return URI.create(target.toString());
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
