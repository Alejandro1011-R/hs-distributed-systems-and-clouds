package com.coffeeplace.importer.ledger;

import com.coffeeplace.importer.model.DeliveryStatus;
import com.coffeeplace.importer.model.LedgerPayment;
import com.coffeeplace.importer.model.PaymentRow;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class PaymentLedger implements AutoCloseable {
    private final Connection connection;

    public PaymentLedger(Path databasePath) throws SQLException {
        this.connection = DriverManager.getConnection("jdbc:sqlite:" + databasePath.toAbsolutePath());
    }

    public void initialize() throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA journal_mode=WAL");
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS payment_imports (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        import_hash TEXT NOT NULL,
                        source_name TEXT NOT NULL,
                        row_number INTEGER NOT NULL,
                        store_id TEXT NOT NULL,
                        idempotency_key TEXT NOT NULL,
                        coffee_type TEXT NOT NULL,
                        price TEXT NOT NULL,
                        currency TEXT NOT NULL,
                        loyalty_card_id TEXT NOT NULL,
                        status TEXT NOT NULL DEFAULT 'PENDING',
                        attempts INTEGER NOT NULL DEFAULT 0,
                        remote_payment_id TEXT,
                        last_error TEXT,
                        created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        UNIQUE(import_hash, row_number, store_id),
                        UNIQUE(store_id, idempotency_key)
                    )
                    """);
        }
    }

    public void importRows(
            String importHash,
            String sourceName,
            String storeId,
            List<PaymentRow> rows
    ) throws SQLException {
        String sql = """
                INSERT OR IGNORE INTO payment_imports (
                    import_hash, source_name, row_number, store_id, idempotency_key,
                    coffee_type, price, currency, loyalty_card_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;

        boolean originalAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (PaymentRow row : rows) {
                statement.setString(1, importHash);
                statement.setString(2, sourceName);
                statement.setInt(3, row.rowNumber());
                statement.setString(4, storeId);
                statement.setString(5, idempotencyKey(storeId, importHash, row.rowNumber()));
                statement.setString(6, row.coffeeType());
                statement.setString(7, row.price().toPlainString());
                statement.setString(8, row.currency());
                statement.setString(9, row.loyaltyCardId());
                statement.addBatch();
            }
            statement.executeBatch();
            connection.commit();
        } catch (SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(originalAutoCommit);
        }
    }

    private static String idempotencyKey(String storeId, String importHash, int rowNumber) {
        String source = storeId + "\0" + importHash + "\0" + rowNumber;
        return UUID.nameUUIDFromBytes(source.getBytes(StandardCharsets.UTF_8)).toString();
    }

    public List<LedgerPayment> findPending(String importHash, String storeId) throws SQLException {
        return findByStatus(importHash, storeId, DeliveryStatus.PENDING);
    }

    public int countByStatus(
            String importHash,
            String storeId,
            DeliveryStatus status
    ) throws SQLException {
        String sql = """
                SELECT COUNT(*) FROM payment_imports
                WHERE import_hash = ? AND store_id = ? AND status = ?
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, importHash);
            statement.setString(2, storeId);
            statement.setString(3, status.name());
            try (ResultSet result = statement.executeQuery()) {
                return result.getInt(1);
            }
        }
    }

    public void markSent(long id, String remotePaymentId, int attempts) throws SQLException {
        updateStatus(id, DeliveryStatus.SENT, remotePaymentId, null, attempts);
    }

    public void markFailed(long id, String error, int attempts) throws SQLException {
        updateStatus(id, DeliveryStatus.FAILED, null, error, attempts);
    }

    public void recordRetryableFailure(long id, String error, int attempts) throws SQLException {
        String sql = """
                UPDATE payment_imports
                SET attempts = attempts + ?, last_error = ?, updated_at = CURRENT_TIMESTAMP
                WHERE id = ?
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, attempts);
            statement.setString(2, error);
            statement.setLong(3, id);
            statement.executeUpdate();
        }
    }

    private List<LedgerPayment> findByStatus(
            String importHash,
            String storeId,
            DeliveryStatus status
    ) throws SQLException {
        String sql = """
                SELECT id, import_hash, row_number, store_id, idempotency_key, coffee_type,
                       price, currency, loyalty_card_id, status
                FROM payment_imports
                WHERE import_hash = ? AND store_id = ? AND status = ?
                ORDER BY row_number
                """;
        List<LedgerPayment> payments = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, importHash);
            statement.setString(2, storeId);
            statement.setString(3, status.name());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    payments.add(new LedgerPayment(
                            result.getLong("id"),
                            result.getString("import_hash"),
                            result.getInt("row_number"),
                            result.getString("store_id"),
                            result.getString("idempotency_key"),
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

    private void updateStatus(
            long id,
            DeliveryStatus status,
            String remotePaymentId,
            String error,
            int attempts
    ) throws SQLException {
        String sql = """
                UPDATE payment_imports
                SET status = ?, attempts = attempts + ?, remote_payment_id = ?,
                    last_error = ?, updated_at = CURRENT_TIMESTAMP
                WHERE id = ?
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, status.name());
            statement.setInt(2, attempts);
            statement.setString(3, remotePaymentId);
            statement.setString(4, error);
            statement.setLong(5, id);
            statement.executeUpdate();
        }
    }

    @Override
    public void close() throws SQLException {
        connection.close();
    }
}
