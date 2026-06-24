package com.coffeeplace.orderahead;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class PostgresOrderAheadRepository implements OrderAheadRepository {
    private static final String CREATE_WORKFLOWS_TABLE = """
            CREATE TABLE IF NOT EXISTS order_ahead_workflows (
                order_id UUID PRIMARY KEY,
                store_id TEXT NOT NULL,
                customer_id TEXT NOT NULL,
                loyalty_card_id TEXT NOT NULL,
                items_json TEXT NOT NULL,
                total_drinks INTEGER NOT NULL,
                ready_drinks INTEGER NOT NULL DEFAULT 0,
                total_amount NUMERIC(12, 2) NOT NULL,
                status VARCHAR(32) NOT NULL,
                scenario VARCHAR(48) NOT NULL,
                inventory_reserved BOOLEAN NOT NULL DEFAULT FALSE,
                payment_charged BOOLEAN NOT NULL DEFAULT FALSE,
                refund_issued BOOLEAN NOT NULL DEFAULT FALSE,
                loyalty_accrued BOOLEAN NOT NULL DEFAULT FALSE,
                barista_ticket_created BOOLEAN NOT NULL DEFAULT FALSE,
                barista_started BOOLEAN NOT NULL DEFAULT FALSE,
                ready_notified BOOLEAN NOT NULL DEFAULT FALSE,
                collected BOOLEAN NOT NULL DEFAULT FALSE,
                cancel_requested BOOLEAN NOT NULL DEFAULT FALSE,
                substitution_accepted BOOLEAN,
                escalated BOOLEAN NOT NULL DEFAULT FALSE,
                waste_applied BOOLEAN NOT NULL DEFAULT FALSE,
                payment_attempts INTEGER NOT NULL DEFAULT 0,
                idempotency_key TEXT NOT NULL,
                remote_payment_id TEXT,
                error TEXT,
                worker_id TEXT,
                claimed_at TIMESTAMPTZ,
                next_run_at TIMESTAMPTZ,
                brew_deadline_at TIMESTAMPTZ,
                pickup_deadline_at TIMESTAMPTZ,
                substitution_deadline_at TIMESTAMPTZ,
                created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                CHECK (status IN (
                    'PLACED',
                    'VALIDATING',
                    'RESERVING_INVENTORY',
                    'WAITING_SUBSTITUTION',
                    'TAKING_PAYMENT',
                    'WAITING_BARISTA_START',
                    'MAKING',
                    'READY_FOR_PICKUP',
                    'COMPLETED',
                    'CANCELLED',
                    'FAILED',
                    'ABANDONED'
                ))
            )
            """;
    private static final String CREATE_EVENTS_TABLE = """
            CREATE TABLE IF NOT EXISTS order_ahead_events (
                id BIGSERIAL PRIMARY KEY,
                order_id UUID NOT NULL REFERENCES order_ahead_workflows(order_id) ON DELETE CASCADE,
                event_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                event_type TEXT NOT NULL,
                message TEXT NOT NULL
            )
            """;
    private static final String CREATE_QUEUE_INDEX = """
            CREATE INDEX IF NOT EXISTS idx_order_ahead_queue
            ON order_ahead_workflows (next_run_at, status, created_at)
            """;
    private static final String CREATE_EVENTS_INDEX = """
            CREATE INDEX IF NOT EXISTS idx_order_ahead_events
            ON order_ahead_events (order_id, event_time, id)
            """;
    private static final TypeReference<List<OrderAheadItem>> ITEMS_TYPE = new TypeReference<>() {
    };

    private final String jdbcUrl;
    private final String username;
    private final String password;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public PostgresOrderAheadRepository(String jdbcUrl, String username, String password) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
    }

    @Override
    public void initialize() throws SQLException {
        try (Connection connection = connection();
             Statement statement = connection.createStatement()) {
            statement.execute(CREATE_WORKFLOWS_TABLE);
            statement.execute(CREATE_EVENTS_TABLE);
            statement.execute(CREATE_QUEUE_INDEX);
            statement.execute(CREATE_EVENTS_INDEX);
        }
    }

    @Override
    public void create(OrderAheadWorkflowState state) throws Exception {
        String sql = """
                INSERT INTO order_ahead_workflows (
                    order_id, store_id, customer_id, loyalty_card_id, items_json,
                    total_drinks, ready_drinks, total_amount, status, scenario,
                    idempotency_key, next_run_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setObject(1, state.orderId());
                statement.setString(2, state.storeId());
                statement.setString(3, state.customerId());
                statement.setString(4, state.loyaltyCardId());
                statement.setString(5, objectMapper.writeValueAsString(state.items()));
                statement.setInt(6, state.totalDrinks());
                statement.setInt(7, state.readyDrinks());
                statement.setBigDecimal(8, state.totalAmount());
                statement.setString(9, state.status().name());
                statement.setString(10, state.scenario().name());
                statement.setString(11, state.idempotencyKey());
                setInstant(statement, 12, state.nextRunAt());
                statement.executeUpdate();
                insertEvent(connection, state.orderId(), "ORDER_PLACED", "Order was accepted by the API.");
                connection.commit();
            } catch (Exception e) {
                connection.rollback();
                throw e;
            }
        }
    }

    @Override
    public Optional<OrderAheadDetails> findDetails(UUID orderId) throws Exception {
        Optional<OrderAheadWorkflowState> state = findState(orderId);
        if (state.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(toDetails(state.get(), findEvents(orderId)));
    }

    @Override
    public Optional<OrderAheadWorkflowState> findState(UUID orderId) throws Exception {
        String sql = """
                SELECT *
                FROM order_ahead_workflows
                WHERE order_id = ?
                """;
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, orderId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapState(result));
            }
        }
    }

    @Override
    public Optional<WorkflowClaim> claimNext(String workerId, Duration lease) throws Exception {
        String selectSql = """
                SELECT order_id
                FROM order_ahead_workflows
                WHERE next_run_at IS NOT NULL
                  AND next_run_at <= CURRENT_TIMESTAMP
                  AND status NOT IN ('COMPLETED', 'CANCELLED', 'FAILED', 'ABANDONED')
                  AND (worker_id IS NULL
                       OR claimed_at < CURRENT_TIMESTAMP - (? * INTERVAL '1 millisecond'))
                ORDER BY next_run_at, created_at
                FOR UPDATE SKIP LOCKED
                LIMIT 1
                """;
        String updateSql = """
                UPDATE order_ahead_workflows
                SET worker_id = ?, claimed_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP
                WHERE order_id = ?
                """;
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement select = connection.prepareStatement(selectSql);
                 PreparedStatement update = connection.prepareStatement(updateSql)) {
                select.setLong(1, lease.toMillis());
                try (ResultSet result = select.executeQuery()) {
                    if (!result.next()) {
                        connection.commit();
                        return Optional.empty();
                    }
                    UUID orderId = result.getObject("order_id", UUID.class);
                    update.setString(1, workerId);
                    update.setObject(2, orderId);
                    update.executeUpdate();
                    connection.commit();
                    return Optional.of(new WorkflowClaim(orderId));
                }
            } catch (Exception e) {
                connection.rollback();
                throw e;
            }
        }
    }

    @Override
    public void save(OrderAheadWorkflowState state) throws Exception {
        String sql = """
                UPDATE order_ahead_workflows
                SET ready_drinks = GREATEST(ready_drinks, ?),
                    total_amount = ?,
                    status = ?,
                    inventory_reserved = ?,
                    payment_charged = ?,
                    refund_issued = ?,
                    loyalty_accrued = ?,
                    barista_ticket_created = ?,
                    barista_started = barista_started OR ?,
                    ready_notified = ?,
                    collected = collected OR ?,
                    cancel_requested = ?,
                    substitution_accepted = COALESCE(substitution_accepted, ?),
                    escalated = ?,
                    waste_applied = ?,
                    payment_attempts = ?,
                    remote_payment_id = ?,
                    error = ?,
                    worker_id = NULL,
                    claimed_at = NULL,
                    next_run_at = ?,
                    brew_deadline_at = ?,
                    pickup_deadline_at = ?,
                    substitution_deadline_at = ?,
                    updated_at = CURRENT_TIMESTAMP
                WHERE order_id = ?
                """;
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, state.readyDrinks());
            statement.setBigDecimal(2, state.totalAmount());
            statement.setString(3, state.status().name());
            statement.setBoolean(4, state.inventoryReserved());
            statement.setBoolean(5, state.paymentCharged());
            statement.setBoolean(6, state.refundIssued());
            statement.setBoolean(7, state.loyaltyAccrued());
            statement.setBoolean(8, state.baristaTicketCreated());
            statement.setBoolean(9, state.baristaStarted());
            statement.setBoolean(10, state.readyNotified());
            statement.setBoolean(11, state.collected());
            statement.setBoolean(12, state.cancelRequested());
            if (state.substitutionAccepted() == null) {
                statement.setNull(13, Types.BOOLEAN);
            } else {
                statement.setBoolean(13, state.substitutionAccepted());
            }
            statement.setBoolean(14, state.escalated());
            statement.setBoolean(15, state.wasteApplied());
            statement.setInt(16, state.paymentAttempts());
            statement.setString(17, state.remotePaymentId());
            statement.setString(18, state.error());
            setInstant(statement, 19, state.nextRunAt());
            setInstant(statement, 20, state.brewDeadlineAt());
            setInstant(statement, 21, state.pickupDeadlineAt());
            setInstant(statement, 22, state.substitutionDeadlineAt());
            statement.setObject(23, state.orderId());
            statement.executeUpdate();
        }
    }

    @Override
    public void addEvent(UUID orderId, String eventType, String message) throws Exception {
        try (Connection connection = connection()) {
            insertEvent(connection, orderId, eventType, message);
        }
    }

    @Override
    public boolean signalBaristaStarted(UUID orderId) throws Exception {
        return signal(orderId, "barista_started = TRUE", "BARISTA_STARTED", "Barista started making the order.");
    }

    @Override
    public boolean signalDrinkReady(UUID orderId, int quantity) throws Exception {
        String sql = """
                UPDATE order_ahead_workflows
                SET ready_drinks = LEAST(total_drinks, ready_drinks + ?),
                    next_run_at = CURRENT_TIMESTAMP,
                    updated_at = CURRENT_TIMESTAMP
                WHERE order_id = ?
                  AND status NOT IN ('COMPLETED', 'CANCELLED', 'FAILED', 'ABANDONED')
                """;
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setInt(1, Math.max(1, quantity));
                statement.setObject(2, orderId);
                int updated = statement.executeUpdate();
                if (updated > 0) {
                    insertEvent(connection, orderId, "DRINK_READY", "Barista marked " + Math.max(1, quantity) + " drink(s) ready.");
                }
                connection.commit();
                return updated > 0;
            } catch (Exception e) {
                connection.rollback();
                throw e;
            }
        }
    }

    @Override
    public boolean signalCollected(UUID orderId) throws Exception {
        return signal(orderId, "collected = TRUE", "CUSTOMER_COLLECTED", "Customer collected the order.");
    }

    @Override
    public boolean signalCancel(UUID orderId) throws Exception {
        return signal(orderId, "cancel_requested = TRUE", "CUSTOMER_CANCELLED", "Customer requested cancellation.");
    }

    @Override
    public boolean signalSubstitution(UUID orderId, boolean accepted) throws Exception {
        String sql = """
                UPDATE order_ahead_workflows
                SET substitution_accepted = ?,
                    next_run_at = CURRENT_TIMESTAMP,
                    updated_at = CURRENT_TIMESTAMP
                WHERE order_id = ?
                  AND status NOT IN ('COMPLETED', 'CANCELLED', 'FAILED', 'ABANDONED')
                """;
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setBoolean(1, accepted);
                statement.setObject(2, orderId);
                int updated = statement.executeUpdate();
                if (updated > 0) {
                    insertEvent(
                            connection,
                            orderId,
                            "SUBSTITUTION_RESPONSE",
                            accepted ? "Customer accepted substitution." : "Customer declined substitution."
                    );
                }
                connection.commit();
                return updated > 0;
            } catch (Exception e) {
                connection.rollback();
                throw e;
            }
        }
    }

    private boolean signal(UUID orderId, String assignment, String eventType, String message) throws Exception {
        String sql = """
                UPDATE order_ahead_workflows
                SET %s,
                    next_run_at = CURRENT_TIMESTAMP,
                    updated_at = CURRENT_TIMESTAMP
                WHERE order_id = ?
                  AND status NOT IN ('COMPLETED', 'CANCELLED', 'FAILED', 'ABANDONED')
                """.formatted(assignment);
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setObject(1, orderId);
                int updated = statement.executeUpdate();
                if (updated > 0) {
                    insertEvent(connection, orderId, eventType, message);
                }
                connection.commit();
                return updated > 0;
            } catch (Exception e) {
                connection.rollback();
                throw e;
            }
        }
    }

    private List<OrderAheadEvent> findEvents(UUID orderId) throws Exception {
        String sql = """
                SELECT event_time, event_type, message
                FROM order_ahead_events
                WHERE order_id = ?
                ORDER BY event_time, id
                """;
        List<OrderAheadEvent> events = new ArrayList<>();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, orderId);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    events.add(new OrderAheadEvent(
                            instant(result, "event_time"),
                            result.getString("event_type"),
                            result.getString("message")
                    ));
                }
            }
        }
        return List.copyOf(events);
    }

    private OrderAheadDetails toDetails(OrderAheadWorkflowState state, List<OrderAheadEvent> events) {
        return new OrderAheadDetails(
                state.orderId(),
                state.storeId(),
                state.customerId(),
                state.loyaltyCardId(),
                state.items(),
                state.totalAmount(),
                state.status(),
                state.scenario(),
                state.readyDrinks(),
                state.totalDrinks(),
                state.inventoryReserved(),
                state.paymentCharged(),
                state.refundIssued(),
                state.loyaltyAccrued(),
                state.baristaTicketCreated(),
                state.baristaStarted(),
                state.readyNotified(),
                state.collected(),
                state.cancelRequested(),
                state.substitutionAccepted(),
                state.escalated(),
                state.wasteApplied(),
                state.paymentAttempts(),
                state.idempotencyKey(),
                state.remotePaymentId(),
                state.error(),
                state.nextRunAt(),
                state.brewDeadlineAt(),
                state.pickupDeadlineAt(),
                state.substitutionDeadlineAt(),
                state.createdAt(),
                state.updatedAt(),
                events
        );
    }

    private OrderAheadWorkflowState mapState(ResultSet result) throws Exception {
        OrderAheadWorkflowState state = new OrderAheadWorkflowState();
        state.orderId(result.getObject("order_id", UUID.class));
        state.storeId(result.getString("store_id"));
        state.customerId(result.getString("customer_id"));
        state.loyaltyCardId(result.getString("loyalty_card_id"));
        state.items(objectMapper.readValue(result.getString("items_json"), ITEMS_TYPE));
        state.totalDrinks(result.getInt("total_drinks"));
        state.readyDrinks(result.getInt("ready_drinks"));
        state.totalAmount(result.getBigDecimal("total_amount"));
        state.status(OrderAheadStatus.valueOf(result.getString("status")));
        state.scenario(DemoScenario.valueOf(result.getString("scenario")));
        state.inventoryReserved(result.getBoolean("inventory_reserved"));
        state.paymentCharged(result.getBoolean("payment_charged"));
        state.refundIssued(result.getBoolean("refund_issued"));
        state.loyaltyAccrued(result.getBoolean("loyalty_accrued"));
        state.baristaTicketCreated(result.getBoolean("barista_ticket_created"));
        state.baristaStarted(result.getBoolean("barista_started"));
        state.readyNotified(result.getBoolean("ready_notified"));
        state.collected(result.getBoolean("collected"));
        state.cancelRequested(result.getBoolean("cancel_requested"));
        boolean substitution = result.getBoolean("substitution_accepted");
        state.substitutionAccepted(result.wasNull() ? null : substitution);
        state.escalated(result.getBoolean("escalated"));
        state.wasteApplied(result.getBoolean("waste_applied"));
        state.paymentAttempts(result.getInt("payment_attempts"));
        state.idempotencyKey(result.getString("idempotency_key"));
        state.remotePaymentId(result.getString("remote_payment_id"));
        state.error(result.getString("error"));
        state.nextRunAt(instantOrNull(result, "next_run_at"));
        state.brewDeadlineAt(instantOrNull(result, "brew_deadline_at"));
        state.pickupDeadlineAt(instantOrNull(result, "pickup_deadline_at"));
        state.substitutionDeadlineAt(instantOrNull(result, "substitution_deadline_at"));
        state.createdAt(instant(result, "created_at"));
        state.updatedAt(instant(result, "updated_at"));
        return state;
    }

    private void insertEvent(Connection connection, UUID orderId, String eventType, String message) throws SQLException {
        String sql = """
                INSERT INTO order_ahead_events (order_id, event_type, message)
                VALUES (?, ?, ?)
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, orderId);
            statement.setString(2, eventType);
            statement.setString(3, message);
            statement.executeUpdate();
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, username, password);
    }

    private static void setInstant(PreparedStatement statement, int index, Instant value) throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
            return;
        }
        statement.setObject(index, OffsetDateTime.ofInstant(value, ZoneOffset.UTC));
    }

    private static Instant instant(ResultSet result, String column) throws SQLException {
        return result.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static Instant instantOrNull(ResultSet result, String column) throws SQLException {
        OffsetDateTime value = result.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
