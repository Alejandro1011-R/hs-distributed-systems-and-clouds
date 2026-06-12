package com.coffeeplace.loadbalancer;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;

@Command(
        name = "redirect-load-balancer",
        mixinStandardHelpOptions = true,
        description = "Distributes requests between healthy backends using HTTP 302 redirects."
)
public final class RedirectLoadBalancerCommand implements Callable<Integer> {
    @Option(
            names = {"--backend", "--backends"},
            required = true,
            split = ",",
            description = "Backend base URL. Repeat the option or use a comma-separated list."
    )
    private List<URI> backends;

    @Option(names = "--host", defaultValue = "0.0.0.0", description = "Address to bind.")
    private String host;

    @Option(names = "--port", defaultValue = "8080", description = "Port to listen on.")
    private int port;

    @Option(names = "--health-path", defaultValue = "/health", description = "Backend health-check path.")
    private String healthPath;

    @Option(names = "--health-interval-seconds", defaultValue = "5")
    private int healthIntervalSeconds;

    @Option(names = "--health-timeout-seconds", defaultValue = "2")
    private int healthTimeoutSeconds;

    @Override
    public Integer call() throws Exception {
        if (port < 0 || port > 65_535
                || healthIntervalSeconds < 1
                || healthTimeoutSeconds < 1) {
            System.err.println("Port and health-check durations are invalid.");
            return 2;
        }

        BackendPool pool = new BackendPool(backends);
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(healthTimeoutSeconds))
                .build();

        try (BackendHealthMonitor monitor = new BackendHealthMonitor(
                pool,
                client,
                healthPath,
                Duration.ofSeconds(healthTimeoutSeconds),
                Duration.ofSeconds(healthIntervalSeconds)
        ); RedirectLoadBalancerServer server = new RedirectLoadBalancerServer(
                new InetSocketAddress(host, port),
                pool
        )) {
            monitor.start();
            server.start();
            System.out.printf(
                    "Redirect load balancer listening on http://%s:%d with %d backend(s)%n",
                    host,
                    server.port(),
                    backends.size()
            );
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                monitor.close();
                server.close();
            }));
            new CountDownLatch(1).await();
        }
        return 0;
    }
}
