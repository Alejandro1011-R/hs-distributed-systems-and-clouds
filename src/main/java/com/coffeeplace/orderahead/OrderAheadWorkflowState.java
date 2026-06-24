package com.coffeeplace.orderahead;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class OrderAheadWorkflowState {
    private UUID orderId;
    private String storeId;
    private String customerId;
    private String loyaltyCardId;
    private List<OrderAheadItem> items;
    private int totalDrinks;
    private int readyDrinks;
    private BigDecimal totalAmount;
    private OrderAheadStatus status;
    private DemoScenario scenario;
    private boolean inventoryReserved;
    private boolean paymentCharged;
    private boolean refundIssued;
    private boolean loyaltyAccrued;
    private boolean baristaTicketCreated;
    private boolean baristaStarted;
    private boolean readyNotified;
    private boolean collected;
    private boolean cancelRequested;
    private Boolean substitutionAccepted;
    private boolean escalated;
    private boolean wasteApplied;
    private int paymentAttempts;
    private String idempotencyKey;
    private String remotePaymentId;
    private String error;
    private Instant nextRunAt;
    private Instant brewDeadlineAt;
    private Instant pickupDeadlineAt;
    private Instant substitutionDeadlineAt;
    private Instant createdAt;
    private Instant updatedAt;

    public UUID orderId() {
        return orderId;
    }

    public void orderId(UUID orderId) {
        this.orderId = orderId;
    }

    public String storeId() {
        return storeId;
    }

    public void storeId(String storeId) {
        this.storeId = storeId;
    }

    public String customerId() {
        return customerId;
    }

    public void customerId(String customerId) {
        this.customerId = customerId;
    }

    public String loyaltyCardId() {
        return loyaltyCardId;
    }

    public void loyaltyCardId(String loyaltyCardId) {
        this.loyaltyCardId = loyaltyCardId;
    }

    public List<OrderAheadItem> items() {
        return items;
    }

    public void items(List<OrderAheadItem> items) {
        this.items = List.copyOf(items);
    }

    public int totalDrinks() {
        return totalDrinks;
    }

    public void totalDrinks(int totalDrinks) {
        this.totalDrinks = totalDrinks;
    }

    public int readyDrinks() {
        return readyDrinks;
    }

    public void readyDrinks(int readyDrinks) {
        this.readyDrinks = readyDrinks;
    }

    public BigDecimal totalAmount() {
        return totalAmount;
    }

    public void totalAmount(BigDecimal totalAmount) {
        this.totalAmount = totalAmount;
    }

    public OrderAheadStatus status() {
        return status;
    }

    public void status(OrderAheadStatus status) {
        this.status = status;
    }

    public DemoScenario scenario() {
        return scenario;
    }

    public void scenario(DemoScenario scenario) {
        this.scenario = scenario;
    }

    public boolean inventoryReserved() {
        return inventoryReserved;
    }

    public void inventoryReserved(boolean inventoryReserved) {
        this.inventoryReserved = inventoryReserved;
    }

    public boolean paymentCharged() {
        return paymentCharged;
    }

    public void paymentCharged(boolean paymentCharged) {
        this.paymentCharged = paymentCharged;
    }

    public boolean refundIssued() {
        return refundIssued;
    }

    public void refundIssued(boolean refundIssued) {
        this.refundIssued = refundIssued;
    }

    public boolean loyaltyAccrued() {
        return loyaltyAccrued;
    }

    public void loyaltyAccrued(boolean loyaltyAccrued) {
        this.loyaltyAccrued = loyaltyAccrued;
    }

    public boolean baristaTicketCreated() {
        return baristaTicketCreated;
    }

    public void baristaTicketCreated(boolean baristaTicketCreated) {
        this.baristaTicketCreated = baristaTicketCreated;
    }

    public boolean baristaStarted() {
        return baristaStarted;
    }

    public void baristaStarted(boolean baristaStarted) {
        this.baristaStarted = baristaStarted;
    }

    public boolean readyNotified() {
        return readyNotified;
    }

    public void readyNotified(boolean readyNotified) {
        this.readyNotified = readyNotified;
    }

    public boolean collected() {
        return collected;
    }

    public void collected(boolean collected) {
        this.collected = collected;
    }

    public boolean cancelRequested() {
        return cancelRequested;
    }

    public void cancelRequested(boolean cancelRequested) {
        this.cancelRequested = cancelRequested;
    }

    public Boolean substitutionAccepted() {
        return substitutionAccepted;
    }

    public void substitutionAccepted(Boolean substitutionAccepted) {
        this.substitutionAccepted = substitutionAccepted;
    }

    public boolean escalated() {
        return escalated;
    }

    public void escalated(boolean escalated) {
        this.escalated = escalated;
    }

    public boolean wasteApplied() {
        return wasteApplied;
    }

    public void wasteApplied(boolean wasteApplied) {
        this.wasteApplied = wasteApplied;
    }

    public int paymentAttempts() {
        return paymentAttempts;
    }

    public void paymentAttempts(int paymentAttempts) {
        this.paymentAttempts = paymentAttempts;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public void idempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String remotePaymentId() {
        return remotePaymentId;
    }

    public void remotePaymentId(String remotePaymentId) {
        this.remotePaymentId = remotePaymentId;
    }

    public String error() {
        return error;
    }

    public void error(String error) {
        this.error = error;
    }

    public Instant nextRunAt() {
        return nextRunAt;
    }

    public void nextRunAt(Instant nextRunAt) {
        this.nextRunAt = nextRunAt;
    }

    public Instant brewDeadlineAt() {
        return brewDeadlineAt;
    }

    public void brewDeadlineAt(Instant brewDeadlineAt) {
        this.brewDeadlineAt = brewDeadlineAt;
    }

    public Instant pickupDeadlineAt() {
        return pickupDeadlineAt;
    }

    public void pickupDeadlineAt(Instant pickupDeadlineAt) {
        this.pickupDeadlineAt = pickupDeadlineAt;
    }

    public Instant substitutionDeadlineAt() {
        return substitutionDeadlineAt;
    }

    public void substitutionDeadlineAt(Instant substitutionDeadlineAt) {
        this.substitutionDeadlineAt = substitutionDeadlineAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public void createdAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public void updatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
