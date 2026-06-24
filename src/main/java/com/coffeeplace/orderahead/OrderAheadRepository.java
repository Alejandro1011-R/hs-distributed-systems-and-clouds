package com.coffeeplace.orderahead;

import java.sql.SQLException;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

public interface OrderAheadRepository {
    void initialize() throws SQLException;

    void create(OrderAheadWorkflowState state) throws Exception;

    Optional<OrderAheadDetails> findDetails(UUID orderId) throws Exception;

    Optional<OrderAheadWorkflowState> findState(UUID orderId) throws Exception;

    Optional<WorkflowClaim> claimNext(String workerId, Duration lease) throws Exception;

    void save(OrderAheadWorkflowState state) throws Exception;

    void addEvent(UUID orderId, String eventType, String message) throws Exception;

    boolean signalBaristaStarted(UUID orderId) throws Exception;

    boolean signalDrinkReady(UUID orderId, int quantity) throws Exception;

    boolean signalCollected(UUID orderId) throws Exception;

    boolean signalCancel(UUID orderId) throws Exception;

    boolean signalSubstitution(UUID orderId, boolean accepted) throws Exception;
}
