package com.example.billing.adapter.web;

import com.example.billing.application.WebhookSigner;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * HTTP client of the running service for payment scenarios: invoices, payments, refunds and signed webhooks.
 */
public final class PaymentApi {

    public static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private final int port;
    private final JdbcClient jdbc;

    public record Reply(int status, JsonNode json, Duration elapsed) {

        public String text(String field) {
            JsonNode node = json.get(field);
            return node == null || node.isNull() ? null : node.asString();
        }

        public boolean is(int expectedStatus, String error, String detail) {
            return status == expectedStatus && error.equals(text("error")) && detail.equals(text("detail"));
        }
    }

    public record OpenInvoice(String id, String accountId, String subscriptionId) {
    }

    public PaymentApi(int port, JdbcClient jdbc) {
        this.port = port;
        this.jdbc = jdbc;
    }

    /**
     * Organization {@code externalRef} subscribed to PAY_M x 2 from 2027-03-01: an OPEN invoice with total 120.50.
     */
    public OpenInvoice openInvoice(String externalRef) {
        if (get("/api/plans/PAY_M").status() == 404) {
            post("/api/plans", "{\"code\":\"PAY_M\",\"name\":\"Pay monthly\",\"tier\":\"GROWTH\",\"cycle\":\"MONTHLY\","
                    + "\"basePrice\":\"60.25\",\"includedUnits\":100,\"overageUnitPrice\":\"0.10\"}");
        }
        String accountId = post("/api/accounts", "{\"externalRef\":\"" + externalRef + "\",\"name\":\"Org\"}").text("id");
        JsonNode invoice = post("/api/subscriptions", "{\"accountId\":\"" + accountId + "\",\"planCode\":\"PAY_M\","
                + "\"seats\":2,\"startDate\":\"2027-03-01\"}").json().get("initialInvoice");
        return new OpenInvoice(invoice.get("id").asString(), accountId, invoice.get("subscriptionId").asString());
    }

    public Reply pay(String invoiceId, String idempotencyKey) {
        return post("/api/invoices/" + invoiceId + "/payments", "{\"idempotencyKey\":\"" + idempotencyKey + "\"}");
    }

    public Reply refund(String paymentId, String idempotencyKey, String amount) {
        return post("/api/payments/" + paymentId + "/refunds",
                "{\"idempotencyKey\":\"" + idempotencyKey + "\",\"amount\":\"" + amount + "\"}");
    }

    public Reply reconcile() {
        return post("/api/payments/reconcile", "");
    }

    public Reply webhook(Map<String, Object> fields) {
        byte[] body = WebhookSigner.json(fields);
        return webhook(body, WebhookSigner.header(body));
    }

    public Reply webhook(byte[] body, String signature) {
        HttpRequest.Builder request = request("/api/payment-gateway/webhooks")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        if (signature != null) {
            request.header("Gateway-Signature", signature);
        }
        return send(request.build());
    }

    public Reply get(String path) {
        return send(request(path).GET().build());
    }

    public Reply post(String path, String jsonBody) {
        return send(request(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody)).build());
    }

    public int count(String sql, Object... params) {
        return jdbc.sql(sql).params(params).query(Integer.class).single();
    }

    public void cleanDatabase() {
        for (String table : new String[] {"refunds", "payments", "outbox_events", "payment_gateway_events",
                "invoice_lines", "invoices", "usage_records", "subscriptions", "accounts", "plans", "audit_events"}) {
            jdbc.sql("DELETE FROM " + table).update();
        }
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(30));
    }

    private static Reply send(HttpRequest request) {
        long started = System.nanoTime();
        try {
            HttpResponse<String> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
            Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
            String body = response.body().isBlank() ? "{}" : response.body();
            return new Reply(response.statusCode(), JSON.readTree(body), elapsed);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
