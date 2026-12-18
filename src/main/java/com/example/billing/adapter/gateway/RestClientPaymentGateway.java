package com.example.billing.adapter.gateway;

import com.example.billing.application.ChargeGateway;
import com.example.billing.application.ChargeOrder;
import com.example.billing.application.GatewayReply;
import com.example.billing.application.RefundGateway;
import com.example.billing.application.RefundOrder;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * HTTP client of the payment gateway; timeouts, refused and dropped connections are reported as transient failures.
 */
public class RestClientPaymentGateway implements ChargeGateway, RefundGateway {

    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final int NO_RESPONSE = 0;

    private final RestClient client;
    private final JsonMapper json;
    private final GatewayResponseReader reader;
    private final String currency;

    public RestClientPaymentGateway(RestClient client, JsonMapper json, String currency) {
        this.client = client;
        this.json = json;
        this.reader = new GatewayResponseReader(json);
        this.currency = currency;
    }

    @Override
    public GatewayReply charge(ChargeOrder order) {
        ChargeRequestBody body = new ChargeRequestBody(
                order.paymentId(), order.amount().toString(), currency, "Invoice " + order.invoiceId());
        return post("/v1/charges", order.paymentId(), body, reader::chargeCreated);
    }

    @Override
    public GatewayReply chargeStatus(String paymentId) {
        return get("/v1/charges?merchantReference={reference}", paymentId, reader::chargeStatus);
    }

    @Override
    public GatewayReply refund(RefundOrder order) {
        RefundRequestBody body = new RefundRequestBody(order.chargeId(), order.refundId(), order.amount().toString());
        return post("/v1/refunds", order.refundId(), body, reader::refundCreated);
    }

    @Override
    public GatewayReply refundStatus(String refundId) {
        return get("/v1/refunds?merchantReference={reference}", refundId, reader::refundStatus);
    }

    private GatewayReply post(String path, String idempotencyKey, Object body, Classifier classifier) {
        return exchange(client.post()
                .uri(path)
                .contentType(MediaType.APPLICATION_JSON)
                .header(IDEMPOTENCY_KEY, idempotencyKey)
                .body(json.writeValueAsBytes(body)), classifier);
    }

    private GatewayReply get(String uriTemplate, String reference, Classifier classifier) {
        return exchange(client.get().uri(uriTemplate, reference), classifier);
    }

    private static GatewayReply exchange(RestClient.RequestHeadersSpec<?> request, Classifier classifier) {
        try {
            return request.exchangeForRequiredValue((sent, response) ->
                    classifier.classify(response.getStatusCode().value(), response.getBody().readAllBytes()));
        } catch (ResourceAccessException ex) {
            return GatewayResponseReader.transientFailure(NO_RESPONSE);
        }
    }

    @FunctionalInterface
    private interface Classifier {
        GatewayReply classify(int httpStatus, byte[] body);
    }
}
