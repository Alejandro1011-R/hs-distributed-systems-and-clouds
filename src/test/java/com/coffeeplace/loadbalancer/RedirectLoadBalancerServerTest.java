package com.coffeeplace.loadbalancer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RedirectLoadBalancerServerTest {
    private final HttpClient client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private RedirectLoadBalancerServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.close();
        }
    }

    @Test
    void redirectsRequestsRoundRobinAndPreservesTarget() throws Exception {
        URI first = URI.create("http://localhost:8081");
        URI second = URI.create("http://localhost:8082");
        BackendPool pool = new BackendPool(List.of(first, second));
        pool.setHealthy(first, true);
        pool.setHealthy(second, true);
        start(pool);

        HttpResponse<String> firstResponse = get("/api/v1/imports?source=closing%20shift");
        HttpResponse<String> secondResponse = get("/api/v1/imports?source=closing%20shift");

        assertEquals(302, firstResponse.statusCode());
        assertEquals(
                "http://localhost:8081/api/v1/imports?source=closing%20shift",
                firstResponse.headers().firstValue("Location").orElseThrow()
        );
        assertEquals(302, secondResponse.statusCode());
        assertEquals(
                "http://localhost:8082/api/v1/imports?source=closing%20shift",
                secondResponse.headers().firstValue("Location").orElseThrow()
        );
    }

    @Test
    void returnsServiceUnavailableWhenNoBackendIsHealthy() throws Exception {
        BackendPool pool = new BackendPool(List.of(URI.create("http://localhost:8081")));
        start(pool);

        HttpResponse<String> response = get("/api/v1/imports");

        assertEquals(503, response.statusCode());
    }

    @Test
    void redirectsPostWithoutFollowingIt() throws Exception {
        URI backend = URI.create("http://localhost:8081");
        BackendPool pool = new BackendPool(List.of(backend));
        pool.setHealthy(backend, true);
        start(pool);
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + server.port() + "/api/v1/imports")
                )
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(302, response.statusCode());
        assertEquals(
                "http://localhost:8081/api/v1/imports",
                response.headers().firstValue("Location").orElseThrow()
        );
    }

    @Test
    void exposesBackendStatusesWithoutRedirecting() throws Exception {
        URI backend = URI.create("http://localhost:8081");
        BackendPool pool = new BackendPool(List.of(backend));
        pool.setHealthy(backend, true);
        start(pool);

        HttpResponse<String> response = get("/lb/health");
        JsonNode json = new ObjectMapper().readTree(response.body());

        assertEquals(200, response.statusCode());
        assertEquals("UP", json.get("status").asText());
        assertEquals("http://localhost:8081", json.get("backends").get(0).get("uri").asText());
        assertEquals(true, json.get("backends").get(0).get("healthy").asBoolean());
    }

    private void start(BackendPool pool) throws Exception {
        server = new RedirectLoadBalancerServer(new InetSocketAddress("localhost", 0), pool);
        server.start();
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + server.port() + path)
                )
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
