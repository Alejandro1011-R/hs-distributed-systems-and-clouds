package com.coffeeplace.loadbalancer;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackendHealthMonitorTest {
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void marksBackendHealthyOnlyForSuccessfulProbe() throws Exception {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/health", exchange -> {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();

        URI backend = URI.create("http://localhost:" + server.getAddress().getPort());
        BackendPool pool = new BackendPool(List.of(backend));
        try (BackendHealthMonitor monitor = monitor(pool, "/health")) {
            monitor.checkAll();
        }

        assertTrue(pool.hasHealthyBackend());
    }

    @Test
    void marksBackendUnhealthyForFailedProbe() throws Exception {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/health", exchange -> {
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        server.start();

        URI backend = URI.create("http://localhost:" + server.getAddress().getPort());
        BackendPool pool = new BackendPool(List.of(backend));
        pool.setHealthy(backend, true);
        try (BackendHealthMonitor monitor = monitor(pool, "/health")) {
            monitor.checkAll();
        }

        assertFalse(pool.hasHealthyBackend());
    }

    private BackendHealthMonitor monitor(BackendPool pool, String path) {
        return new BackendHealthMonitor(
                pool,
                HttpClient.newHttpClient(),
                path,
                Duration.ofSeconds(1),
                Duration.ofSeconds(5)
        );
    }
}
