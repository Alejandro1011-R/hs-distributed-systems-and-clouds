package com.coffeeplace.loadbalancer;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class BackendHealthMonitor implements AutoCloseable {
    private final BackendPool pool;
    private final HttpClient client;
    private final String healthPath;
    private final Duration timeout;
    private final Duration interval;
    private final ScheduledExecutorService scheduler;

    public BackendHealthMonitor(
            BackendPool pool,
            HttpClient client,
            String healthPath,
            Duration timeout,
            Duration interval
    ) {
        this.pool = pool;
        this.client = client;
        this.healthPath = normalizeHealthPath(healthPath);
        this.timeout = timeout;
        this.interval = interval;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "backend-health-monitor");
            thread.setDaemon(true);
            return thread;
        });
    }

    public void start() {
        checkAll();
        scheduler.scheduleWithFixedDelay(
                this::checkAllSafely,
                interval.toMillis(),
                interval.toMillis(),
                TimeUnit.MILLISECONDS
        );
    }

    public void checkAll() {
        for (BackendPool.BackendStatus backend : pool.statuses()) {
            pool.setHealthy(backend.uri(), isHealthy(backend.uri()));
        }
    }

    private boolean isHealthy(URI backend) {
        HttpRequest request = HttpRequest.newBuilder(healthUri(backend))
                .timeout(timeout)
                .header("User-Agent", "redirect-load-balancer-health-check")
                .GET()
                .build();
        try {
            int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            return status >= 200 && status < 300;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private URI healthUri(URI backend) {
        return URI.create(backend + healthPath);
    }

    private void checkAllSafely() {
        try {
            checkAll();
        } catch (RuntimeException e) {
            System.err.println("Health check failed: " + e.getMessage());
        }
    }

    private static String normalizeHealthPath(String path) {
        if (path == null || path.isBlank()) {
            return "/";
        }
        return path.startsWith("/") ? path : "/" + path;
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
