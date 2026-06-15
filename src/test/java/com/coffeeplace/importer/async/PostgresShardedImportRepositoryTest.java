package com.coffeeplace.importer.async;

import com.coffeeplace.importer.model.PaymentRow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "RUN_POSTGRES_TESTS", matches = "true")
class PostgresShardedImportRepositoryTest {
    private static final String SHARD_0 = "jdbc:postgresql://localhost:5433/coffee";
    private static final String SHARD_1 = "jdbc:postgresql://localhost:5434/coffee";

    private ShardRouter router;
    private PostgresShardedImportRepository repository;

    @BeforeEach
    void initialize() throws Exception {
        router = new ShardRouter(List.of(
                new ShardConfig("shard-0", SHARD_0, "coffee", "coffee"),
                new ShardConfig("shard-1", SHARD_1, "coffee", "coffee")
        ));
        repository = new PostgresShardedImportRepository(router);
        repository.initialize();
        clearShard(SHARD_0);
        clearShard(SHARD_1);
    }

    @AfterEach
    void clear() throws Exception {
        clearShard(SHARD_0);
        clearShard(SHARD_1);
    }

    @Test
    void storesRequestsAndPaymentsOnTheRoutedPhysicalShard() throws Exception {
        UUID shardZeroRequest = requestForShard(0);
        UUID shardOneRequest = requestForShard(1);

        repository.createImport(
                shardZeroRequest,
                "a".repeat(64),
                "first.csv",
                "store-1",
                List.of(paymentRow())
        );
        repository.createImport(
                shardOneRequest,
                "b".repeat(64),
                "second.csv",
                "store-2",
                List.of(paymentRow())
        );

        assertEquals(1, count(SHARD_0, "import_requests"));
        assertEquals(1, count(SHARD_0, "payments"));
        assertEquals(1, count(SHARD_1, "import_requests"));
        assertEquals(1, count(SHARD_1, "payments"));
        assertEquals(
                ImportRequestStatus.PENDING,
                repository.findStatus(shardZeroRequest).orElseThrow().status()
        );
        assertEquals(
                ImportRequestStatus.PENDING,
                repository.findStatus(shardOneRequest).orElseThrow().status()
        );
    }

    @Test
    void aClaimedRequestCannotBeClaimedByAnotherWorker() throws Exception {
        UUID requestId = requestForShard(0);
        repository.createImport(
                requestId,
                "c".repeat(64),
                "payments.csv",
                "store-1",
                List.of(paymentRow())
        );

        ClaimedImport firstClaim = repository.claimNext(
                0,
                "worker-1",
                Duration.ofMinutes(10)
        ).orElseThrow();

        assertEquals(requestId, firstClaim.requestId());
        assertTrue(repository.claimNext(
                0,
                "worker-2",
                Duration.ofMinutes(10)
        ).isEmpty());
    }

    @Test
    void completesTheRequestAfterEveryPaymentIsSent() throws Exception {
        UUID requestId = requestForShard(1);
        repository.createImport(
                requestId,
                "d".repeat(64),
                "payments.csv",
                "store-1",
                List.of(paymentRow())
        );
        repository.claimNext(1, "worker-1", Duration.ofMinutes(10)).orElseThrow();
        var payment = repository.findPendingPayments(1, requestId).getFirst();

        repository.markPaymentSent(1, payment.id(), "remote-1", 1);
        ImportRequestStatus finalStatus = repository.finishProcessing(
                1,
                requestId,
                Duration.ofSeconds(10)
        );

        AsyncImportStatus status = repository.findStatus(requestId).orElseThrow();
        assertEquals(ImportRequestStatus.DONE, finalStatus);
        assertEquals(ImportRequestStatus.DONE, status.status());
        assertEquals(1, status.processedPayments());
        assertEquals(0, status.failedPayments());
    }

    private UUID requestForShard(int expectedShard) {
        while (true) {
            UUID candidate = UUID.randomUUID();
            if (router.shardIndex(candidate) == expectedShard) {
                return candidate;
            }
        }
    }

    private PaymentRow paymentRow() {
        return new PaymentRow(
                2,
                "LATTE",
                new BigDecimal("3.50"),
                "EUR",
                "card-1"
        );
    }

    private void clearShard(String jdbcUrl) throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, "coffee", "coffee");
             Statement statement = connection.createStatement()) {
            statement.execute("TRUNCATE TABLE payments, import_requests RESTART IDENTITY CASCADE");
        }
    }

    private int count(String jdbcUrl, String table) throws Exception {
        try (Connection connection = DriverManager.getConnection(jdbcUrl, "coffee", "coffee");
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            result.next();
            return result.getInt(1);
        }
    }
}
