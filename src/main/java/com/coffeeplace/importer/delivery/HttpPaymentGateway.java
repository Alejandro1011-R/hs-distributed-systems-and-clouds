package com.coffeeplace.importer.delivery;

import com.coffeeplace.importer.model.LedgerPayment;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

public final class HttpPaymentGateway implements PaymentGateway {
    private final HttpClient client;
    private final URI endpoint;
    private final Duration requestTimeout;
    private final ObjectMapper objectMapper;

    public HttpPaymentGateway(HttpClient client, URI baseUrl, Duration requestTimeout) {
        this.client = client;
        this.endpoint = endpoint(baseUrl);
        this.requestTimeout = requestTimeout;
        this.objectMapper = new ObjectMapper();
    }

    @Override
    public DeliveryResult send(LedgerPayment payment) {
        try {
            String json = objectMapper.writeValueAsString(Map.of(
                    "coffeeType", payment.coffeeType(),
                    "price", payment.price(),
                    "currency", payment.currency(),
                    "loyaltyCardId", payment.loyaltyCardId()
            ));
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(requestTimeout)
                    .header("Store-Id", payment.storeId())
                    .header("Idempotency-Key", payment.idempotencyKey())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return classify(response.statusCode(), response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return DeliveryResult.retryableFailure("Request interrupted");
        } catch (IOException e) {
            return DeliveryResult.retryableFailure(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private DeliveryResult classify(int statusCode, String responseBody) {
        if (statusCode == 200 || statusCode == 201) {
            String paymentId = extractPaymentId(responseBody);
            return statusCode == 201
                    ? DeliveryResult.created(paymentId)
                    : DeliveryResult.alreadyProcessed(paymentId);
        }
        if (statusCode == 429 || statusCode >= 500) {
            return DeliveryResult.retryableFailure("HTTP " + statusCode + ": " + responseBody);
        }
        return DeliveryResult.permanentFailure("HTTP " + statusCode + ": " + responseBody);
    }

    private String extractPaymentId(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode paymentId = root.get("paymentId");
            return paymentId == null || paymentId.isNull() ? null : paymentId.asText();
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static URI endpoint(URI baseUrl) {
        String normalized = baseUrl.toString().replaceAll("/+$", "");
        return URI.create(normalized + "/api/v1/payments");
    }
}

