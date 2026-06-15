package com.coffeeplace.loadbalancer;

import java.net.URI;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class BackendPool {
    private final List<Backend> backends;
    private final AtomicLong nextIndex = new AtomicLong();

    public BackendPool(List<URI> backendUris) {
        if (backendUris == null || backendUris.isEmpty()) {
            throw new IllegalArgumentException("At least one backend is required");
        }
        this.backends = backendUris.stream()
                .map(BackendPool::normalize)
                .distinct()
                .map(Backend::new)
                .toList();
    }

    public URI select() {
        List<Backend> healthy = backends.stream()
                .filter(Backend::isHealthy)
                .toList();
        if (healthy.isEmpty()) {
            return null;
        }

        long index = nextIndex.getAndIncrement();
        return healthy.get((int) Math.floorMod(index, healthy.size())).uri();
    }

    public void setHealthy(URI backendUri, boolean healthy) {
        URI normalized = normalize(backendUri);
        backends.stream()
                .filter(backend -> backend.uri().equals(normalized))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown backend: " + backendUri))
                .setHealthy(healthy);
    }

    public List<BackendStatus> statuses() {
        return backends.stream()
                .map(backend -> new BackendStatus(backend.uri(), backend.isHealthy()))
                .toList();
    }

    public boolean hasHealthyBackend() {
        return backends.stream().anyMatch(Backend::isHealthy);
    }

    private static URI normalize(URI uri) {
        if (uri == null || uri.getScheme() == null || uri.getHost() == null) {
            throw new IllegalArgumentException("Backend must be an absolute HTTP(S) URI: " + uri);
        }
        if (!uri.getScheme().equalsIgnoreCase("http") && !uri.getScheme().equalsIgnoreCase("https")) {
            throw new IllegalArgumentException("Backend must use HTTP or HTTPS: " + uri);
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("Backend must not contain a query or fragment: " + uri);
        }

        String normalized = uri.toString().replaceAll("/+$", "");
        return URI.create(normalized);
    }

    private static final class Backend {
        private final URI uri;
        private final AtomicBoolean healthy = new AtomicBoolean();

        private Backend(URI uri) {
            this.uri = uri;
        }

        private URI uri() {
            return uri;
        }

        private boolean isHealthy() {
            return healthy.get();
        }

        private void setHealthy(boolean value) {
            healthy.set(value);
        }
    }

    public record BackendStatus(URI uri, boolean healthy) {
    }
}
