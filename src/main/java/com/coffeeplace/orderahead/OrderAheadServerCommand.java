package com.coffeeplace.orderahead;

import com.coffeeplace.importer.delivery.HttpPaymentGateway;
import com.coffeeplace.importer.delivery.PaymentGateway;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;

@Command(
        name = "payment-importer order-ahead",
        mixinStandardHelpOptions = true,
        description = "Runs the durable order-ahead workflow server and worker."
)
public final class OrderAheadServerCommand implements Callable<Integer> {
    @Option(names = "--host", defaultValue = "0.0.0.0", description = "Address to bind.")
    private String host;

    @Option(names = "--port", defaultValue = "8090", description = "Port to listen on.")
    private int port;

    @Option(
            names = "--database-url",
            defaultValue = "jdbc:postgresql://localhost:5433/coffee",
            description = "PostgreSQL JDBC URL for durable workflow state."
    )
    private String databaseUrl;

    @Option(names = "--db-user", defaultValue = "coffee", description = "PostgreSQL username.")
    private String databaseUser;

    @Option(names = "--db-password", defaultValue = "coffee", description = "PostgreSQL password.")
    private String databasePassword;

    @Option(
            names = "--url",
            description = "Optional Central System base URL. When omitted, payment activity uses deterministic demo success."
    )
    private URI centralSystemUrl;

    @Option(names = "--timeout-seconds", defaultValue = "5", description = "Central System request timeout.")
    private int timeoutSeconds;

    @Option(names = "--worker-poll-millis", defaultValue = "250", description = "Workflow worker poll interval.")
    private int workerPollMillis;

    @Option(names = "--worker-lease-seconds", defaultValue = "60", description = "Claim lease for crashed workers.")
    private int workerLeaseSeconds;

    @Option(names = "--payment-retry-seconds", defaultValue = "2", description = "Base payment retry delay.")
    private int paymentRetrySeconds;

    @Option(names = "--substitution-timeout-seconds", defaultValue = "120", description = "Customer substitution deadline.")
    private int substitutionTimeoutSeconds;

    @Option(names = "--brew-sla-seconds", defaultValue = "600", description = "Barista brew/start SLA timer.")
    private int brewSlaSeconds;

    @Option(names = "--pickup-timeout-seconds", defaultValue = "1800", description = "Pickup expiry timer.")
    private int pickupTimeoutSeconds;

    @Option(names = "--max-body-bytes", defaultValue = "1048576", description = "Maximum JSON body size.")
    private int maxBodyBytes;

    @Override
    public Integer call() throws Exception {
        if (port < 0 || port > 65_535
                || timeoutSeconds < 1
                || workerPollMillis < 1
                || workerLeaseSeconds < 1
                || paymentRetrySeconds < 1
                || substitutionTimeoutSeconds < 1
                || brewSlaSeconds < 1
                || pickupTimeoutSeconds < 1
                || maxBodyBytes < 1) {
            System.err.println("Port, timeout, worker, timer, and body-size values must be valid.");
            return 2;
        }

        PostgresOrderAheadRepository repository = new PostgresOrderAheadRepository(
                databaseUrl,
                databaseUser,
                databasePassword
        );
        repository.initialize();

        Optional<PaymentGateway> paymentGateway = Optional.empty();
        if (centralSystemUrl != null) {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(timeoutSeconds))
                    .build();
            paymentGateway = Optional.of(new HttpPaymentGateway(
                    client,
                    centralSystemUrl,
                    Duration.ofSeconds(timeoutSeconds)
            ));
        }

        Clock clock = Clock.systemUTC();
        OrderAheadActivities activities = new OrderAheadActivities(paymentGateway);
        OrderAheadWorkflowWorker worker = new OrderAheadWorkflowWorker(
                repository,
                activities,
                Duration.ofMillis(workerPollMillis),
                Duration.ofSeconds(workerLeaseSeconds),
                Duration.ofSeconds(paymentRetrySeconds),
                Duration.ofSeconds(substitutionTimeoutSeconds),
                Duration.ofSeconds(brewSlaSeconds),
                Duration.ofSeconds(pickupTimeoutSeconds),
                clock
        );
        OrderAheadService service = new OrderAheadService(repository, clock);

        try (OrderAheadHttpServer server = new OrderAheadHttpServer(
                new InetSocketAddress(host, port),
                service,
                maxBodyBytes
        ); worker) {
            worker.start();
            server.start();
            System.out.printf("Order-ahead workflow server listening on http://%s:%d%n", host, server.port());
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                worker.close();
                server.close();
            }));
            new CountDownLatch(1).await();
        }
        return 0;
    }
}
