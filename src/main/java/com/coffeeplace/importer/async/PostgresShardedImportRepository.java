package com.coffeeplace.importer.async;

import com.coffeeplace.importer.model.DeliveryStatus;
import com.coffeeplace.importer.model.LedgerPayment;
import com.coffeeplace.importer.model.PaymentRow;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class PostgresShardedImportRepository implements AsyncImportRepository {
    private static final String CREATE_REQUESTS_TABLE = """
            CREATE TABLE IF NOT EXISTS import_requests (
                request_id UUID PRIMARY KEY,
                import_hash CHAR(64) NOT NULL,
                source_name TEXT NOT NULL,
                store_id TEXT NOT NULL,
                status VARCHAR(16) NOT NULL,
                total_payments INTEGER NOT NULL,
                processed_payments INTEGER NOT NULL DEFAULT 0,
                failed_payments INTEGER NOT NULL DEFAULT 0,
                worker_id TEXT,
                claimed_at TIMESTAMPTZ,
                next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                error TEXT,
                created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                CHECK (status IN ('PENDING', 'PROCESSING', 'DONE', 'FAILED'))
            )
            """;
    private static final String CREATE_PAYMENTS_TABLE = """
            CREATE TABLE IF NOT EXISTS payments (
                id BIGSERIAL PRIMARY KEY,
                request_id UUID NOT NULL REFERENCES import_requests(request_id) ON DELETE CASCADE,
                row_number INTEGER NOT NULL,
                idempotency_key UUID NOT NULL,
                coffee_type VARCHAR(32) NOT NULL,
                price NUMERIC(12, 2) NOT NULL,
                currency CHAR(3) NOT NULL,
                loyalty_card_id TEXT NOT NULL,
                status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
                attempts INTEGER NOT NULL DEFAULT 0,
                remote_payment_id TEXT,
                last_error TEXT,
                created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                UNIQUE (request_id, row_number),
                CHECK (status IN ('PENDING', 'SENT', 'FAILED'))
            )
            """;
    private static final String CREATE_REQUEST_QUEUE_INDEX = """
            CREATE INDEX IF NOT EXISTS idx_import_requests_queue
            ON import_requests (status, next_attempt_at, created_at)
            """;
    private static final String CREATE_PAYMENTS_REQUEST_INDEX = """
            CREATE INDEX IF NOT EXISTS idx_payments_request_status
            ON payments (request_id, status, row_number)
            """;

    private final ShardRouter router;

    public PostgresShardedImportRepository(ShardRouter router) {
        this.router = router;
    }

    @Override
    public int shardCount() {
        return router.size();
    }

    @Override
    public int shardIndex(UUID requestId) {
        return router.shardIndex(requestId);
    }

    @Override
    public void initialize() throws SQLException {
        for (int index = 0; index < router.size(); index++) {
            try (Connection connection = connection(router.shard(index));
                 Statement statement = connection.createStatement()) {
                statement.execute(CREATE_REQUESTS_TABLE);
                statement.execute(CREATE_PAYMENTS_TABLE);
                statement.execute(CREATE_REQUEST_QUEUE_INDEX);
                statement.execute(CREATE_PAYMENTS_REQUEST_INDEX);
            }
        }
    }

    @Override
    public void createImport(
            UUID requestId,
            String importHash,
            String sourceName,
            String storeId,
            List<PaymentRow> rows
    ) throws SQLException {
        ShardConfig shard = router.shard(requestId);
        String requestSql = """
                INSERT INTO import_requests (
                    request_id, import_hash, source_name, store_id, status, total_payments
                ) VALUES (?, ?, ?, ?, 'PENDING', ?)
                """;
        String paymentSql = """
                INSERT INTO payments (
                    request_id, row_number, idempotency_key, coffee_type,
                    price, currency, loyalty_card_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """;

        try (Connection connection = connection(shard)) {
            connection.setAutoCommit(false);
            try (PreparedStatement request = connection.prepareStatement(requestSql);
                 PreparedStatement payment = connection.prepareStatement(paymentSql)) {
                request.setObject(1, requestId);
                request.setString(2, importHash);
                request.setString(3, sourceName);
                request.setString(4, storeId);
                request.setInt(5, rows.size());
                request.executeUpdate();

                for (PaymentRow row : rows) {
                    payment.setObject(1, requestId);
                    payment.setInt(2, row.rowNumber());
                    payment.setObject(3, idempotencyKey(storeId, importHash, row.rowNumber()));
                    payment.setString(4, row.coffeeType());
                    payment.setBigDecimal(5, row.price());
                    payment.setString(6, row.currency());
                    payment.setString(7, row.loyaltyCardId());
                    payment.addBatch();
                }
                payment.executeBatch();
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        }
    }

    @Override
    public Optional<AsyncImportStatus> findStatus(UUID requestId) throws SQLException {
        String sql = """
                SELECT request_id, status, total_payments, processed_payments,
                       failed_payments, created_at, updated_at, error
                FROM import_requests
                WHERE request_id = ?
                """;
        try (Connection connection = connection(router.shard(requestId));
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, requestId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return Optional.empty();
                }
                return Optional.of(new AsyncImportStatus(
                        result.getObject("request_id", UUID.class),
                        ImportRequestStatus.valueOf(result.getString("status")),
                        result.getInt("total_payments"),
                        result.getInt("processed_payments"),
                        result.getInt("failed_payments"),
                        result.getObject("created_at", java.time.OffsetDateTime.class).toInstant(),
                        result.getObject("updated_at", java.time.OffsetDateTime.class).toInstant(),
                        result.getString("error")
                ));
            }
        }
    }

    @Override
    public Optional<ClaimedImport> claimNext(
            int shardIndex,
            String workerId,
            Duration lease
    ) throws SQLException {
        String selectSql = """
                SELECT request_id, store_id
                FROM import_requests
                WHERE (status = 'PENDING' AND next_attempt_at <= CURRENT_TIMESTAMP)
                   OR (status = 'PROCESSING'
                       AND claimed_at < CURRENT_TIMESTAMP - (? * INTERVAL '1 millisecond'))
                ORDER BY created_at
                FOR UPDATE SKIP LOCKED
                LIMIT 1
                """;
        String updateSql = """
                UPDATE import_requests
                SET status = 'PROCESSING', worker_id = ?, claimed_at = CURRENT_TIMESTAMP,
                    updated_at = CURRENT_TIMESTAMP, error = NULL
                WHERE request_id = ?
                """;

        try (Connection connection = connection(router.shard(shardIndex))) {
            connection.setAutoCommit(false);
            try (PreparedStatement select = connection.prepareStatement(selectSql);
                 PreparedStatement update = connection.prepareStatement(updateSql)) {
                select.setLong(1, lease.toMillis());
                try (ResultSet result = select.executeQuery()) {
                    if (!result.next()) {
                        connection.commit();
                        return Optional.empty();
                    }

                    UUID requestId = result.getObject("request_id", UUID.class);
                    String storeId = result.getString("store_id");
                    update.setString(1, workerId);
                    update.setObject(2, requestId);
                    update.executeUpdate();
                    connection.commit();
                    return Optional.of(new ClaimedImport(requestId, storeId));
                }
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        }
    }

    @Override
    public List<LedgerPayment> findPendingPayments(
            int shardIndex,
            UUID requestId
    ) throws SQLException {
        String sql = """
                SELECT p.id, p.request_id, p.row_number, r.store_id, p.idempotency_key,
                       p.coffee_type, p.price, p.currency, p.loyalty_card_id, p.status
                FROM payments p
                JOIN import_requests r ON r.request_id = p.request_id
                WHERE p.request_id = ? AND p.status = 'PENDING'
                ORDER BY p.row_number
                """;
        List<LedgerPayment> payments = new ArrayList<>();
        try (Connection connection = connection(router.shard(shardIndex));
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, requestId);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    payments.add(new LedgerPayment(
                            result.getLong("id"),
                            result.getObject("request_id", UUID.class).toString(),
                            result.getInt("row_number"),
                            result.getString("store_id"),
                            result.getObject("idempotency_key", UUID.class).toString(),
                            result.getString("coffee_type"),
                            result.getBigDecimal("price"),
                            result.getString("currency"),
                            result.getString("loyalty_card_id"),
                            DeliveryStatus.valueOf(result.getString("status"))
                    ));
                }
            }
        }
        return List.copyOf(payments);
    }

    @Override
    public void markPaymentSent(
            int shardIndex,
            long paymentId,
            String remotePaymentId,
            int attempts
    ) throws SQLException {
        updatePayment(
                shardIndex,
                paymentId,
                "SENT",
                remotePaymentId,
                null,
                attempts
        );
    }

    @Override
    public void markPaymentFailed(
            int shardIndex,
            long paymentId,
            String error,
            int attempts
    ) throws SQLException {
        updatePayment(shardIndex, paymentId, "FAILED", null, error, attempts);
    }

    @Override
    public void recordRetryableFailure(
            int shardIndex,
            long paymentId,
            String error,
            int attempts
    ) throws SQLException {
        updatePayment(shardIndex, paymentId, "PENDING", null, error, attempts);
    }

    @Override
    public ImportRequestStatus finishProcessing(
            int shardIndex,
            UUID requestId,
            Duration retryDelay
    ) throws SQLException {
        String countsSql = """
                SELECT
                    COUNT(*) FILTER (WHERE status = 'SENT') AS sent_count,
                    COUNT(*) FILTER (WHERE status = 'FAILED') AS failed_count,
                    COUNT(*) FILTER (WHERE status = 'PENDING') AS pending_count
                FROM payments
                WHERE request_id = ?
                """;
        String updateSql = """
                UPDATE import_requests
                SET status = ?, processed_payments = ?, failed_payments = ?,
                    next_attempt_at = CURRENT_TIMESTAMP + (? * INTERVAL '1 millisecond'),
                    worker_id = NULL, claimed_at = NULL, error = ?,
                    updated_at = CURRENT_TIMESTAMP
                WHERE request_id = ?
                """;

        try (Connection connection = connection(router.shard(shardIndex))) {
            connection.setAutoCommit(false);
            try (PreparedStatement counts = connection.prepareStatement(countsSql);
                 PreparedStatement update = connection.prepareStatement(updateSql)) {
                counts.setObject(1, requestId);
                try (ResultSet result = counts.executeQuery()) {
                    result.next();
                    int sent = result.getInt("sent_count");
                    int failed = result.getInt("failed_count");
                    int pending = result.getInt("pending_count");
                    ImportRequestStatus status = failed > 0
                            ? ImportRequestStatus.FAILED
                            : pending > 0
                            ? ImportRequestStatus.PENDING
                            : ImportRequestStatus.DONE;
                    String error = failed > 0 ? failed + " payment(s) failed permanently" : null;

                    update.setString(1, status.name());
                    update.setInt(2, sent + failed);
                    update.setInt(3, failed);
                    update.setLong(4, retryDelay.toMillis());
                    update.setString(5, error);
                    update.setObject(6, requestId);
                    update.executeUpdate();
                    connection.commit();
                    return status;
                }
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        }
    }

    private void updatePayment(
            int shardIndex,
            long paymentId,
            String status,
            String remotePaymentId,
            String error,
            int attempts
    ) throws SQLException {
        String sql = """
                WITH updated_payment AS (
                    UPDATE payments
                    SET status = ?, attempts = attempts + ?, remote_payment_id = ?,
                        last_error = ?, updated_at = CURRENT_TIMESTAMP
                    WHERE id = ?
                    RETURNING request_id
                )
                UPDATE import_requests
                SET claimed_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
                WHERE request_id IN (SELECT request_id FROM updated_payment)
                """;
        try (Connection connection = connection(router.shard(shardIndex));
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, status);
            statement.setInt(2, attempts);
            statement.setString(3, remotePaymentId);
            statement.setString(4, error);
            statement.setLong(5, paymentId);
            statement.executeUpdate();
        }
    }

    private static Connection connection(ShardConfig shard) throws SQLException {
        return DriverManager.getConnection(
                shard.jdbcUrl(),
                shard.username(),
                shard.password()
        );
    }

    private static UUID idempotencyKey(String storeId, String importHash, int rowNumber) {
        String source = storeId + "\0" + importHash + "\0" + rowNumber;
        return UUID.nameUUIDFromBytes(source.getBytes(StandardCharsets.UTF_8));
    }
}
