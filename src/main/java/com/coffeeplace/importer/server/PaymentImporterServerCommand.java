package com.coffeeplace.importer.server;

import com.coffeeplace.importer.async.AsyncPaymentImportService;
import com.coffeeplace.importer.async.AsyncPaymentWorker;
import com.coffeeplace.importer.async.PostgresShardedImportRepository;
import com.coffeeplace.importer.async.ShardConfig;
import com.coffeeplace.importer.async.ShardRouter;
import com.coffeeplace.importer.delivery.HttpPaymentGateway;
import com.coffeeplace.importer.delivery.RetryPolicy;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;

@Command(
        name = "payment-importer server",
        mixinStandardHelpOptions = true,
        description = "Runs the CSV payment importer as an HTTP service."
)
public final class PaymentImporterServerCommand implements Callable<Integer> {
    @Option(names = "--url", required = true, description = "Central System base URL.")
    private URI centralSystemUrl;

    @Option(names = "--host", defaultValue = "0.0.0.0", description = "Address to bind.")
    private String host;

    @Option(names = "--port", defaultValue = "8080", description = "Port to listen on.")
    private int port;

    @Option(
            names = {"--shard", "--shards"},
            required = true,
            split = ",",
            description = "PostgreSQL JDBC URL. Repeat or use a comma-separated list."
    )
    private List<String> shardUrls;

    @Option(names = "--db-user", defaultValue = "coffee", description = "PostgreSQL username.")
    private String databaseUser;

    @Option(names = "--db-password", defaultValue = "coffee", description = "PostgreSQL password.")
    private String databasePassword;

    @Option(
            names = "--max-attempts",
            defaultValue = "5",
            description = "Remote delivery attempts per worker cycle."
    )
    private int maxAttempts;

    @Option(
            names = "--timeout-seconds",
            defaultValue = "5",
            description = "Central System request timeout."
    )
    private int timeoutSeconds;

    @Option(
            names = "--max-csv-bytes",
            defaultValue = "10485760",
            description = "Maximum accepted CSV body size."
    )
    private int maxCsvBytes;

    @Option(
            names = "--worker-poll-millis",
            defaultValue = "500",
            description = "Delay between database queue polls."
    )
    private int workerPollMillis;

    @Option(
            names = "--worker-lease-seconds",
            defaultValue = "600",
            description = "Time before an abandoned PROCESSING request can be reclaimed."
    )
    private int workerLeaseSeconds;

    @Option(
            names = "--worker-retry-seconds",
            defaultValue = "10",
            description = "Delay before retrying a request with temporary failures."
    )
    private int workerRetrySeconds;

    @Override
    public Integer call() throws Exception {
        if (port < 0 || port > 65_535
                || maxAttempts < 1
                || timeoutSeconds < 1
                || maxCsvBytes < 1
                || workerPollMillis < 1
                || workerLeaseSeconds < 1
                || workerRetrySeconds < 1) {
            System.err.println("Port, retry, timeout, worker, and CSV size values must be valid.");
            return 2;
        }

        List<ShardConfig> shards = new ArrayList<>();
        for (int index = 0; index < shardUrls.size(); index++) {
            shards.add(new ShardConfig(
                    "shard-" + index,
                    shardUrls.get(index),
                    databaseUser,
                    databasePassword
            ));
        }
        PostgresShardedImportRepository repository = new PostgresShardedImportRepository(
                new ShardRouter(shards)
        );
        repository.initialize();
        AsyncPaymentImportService importer = new AsyncPaymentImportService(repository);
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(timeoutSeconds))
                .build();
        HttpPaymentGateway gateway = new HttpPaymentGateway(
                client,
                centralSystemUrl,
                Duration.ofSeconds(timeoutSeconds)
        );
        RetryPolicy retryPolicy = new RetryPolicy(
                maxAttempts,
                Duration.ofSeconds(1),
                Duration.ofSeconds(8),
                Thread::sleep
        );
        AsyncPaymentWorker worker = new AsyncPaymentWorker(
                repository,
                gateway,
                retryPolicy,
                Duration.ofMillis(workerPollMillis),
                Duration.ofSeconds(workerLeaseSeconds),
                Duration.ofSeconds(workerRetrySeconds)
        );

        try (PaymentImporterHttpServer server = new PaymentImporterHttpServer(
                new InetSocketAddress(host, port),
                importer,
                maxCsvBytes
        ); worker) {
            worker.start();
            server.start();
            System.out.printf(
                    "Async payment importer listening on http://%s:%d with %d shard(s)%n",
                    host,
                    server.port(),
                    repository.shardCount()
            );
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                worker.close();
                server.close();
            }));
            new CountDownLatch(1).await();
        }
        return 0;
    }
}
