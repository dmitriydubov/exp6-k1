package com.example.billing.adapter.web;

import com.example.billing.application.WebhookService;
import java.util.Objects;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP endpoint for payment gateway notifications; the raw body is passed on unparsed for the signature check.
 */
@RestController
@RequestMapping("/api/payment-gateway/webhooks")
public class GatewayWebhookController {

    private final WebhookService webhooks;

    public GatewayWebhookController(WebhookService webhooks) {
        this.webhooks = webhooks;
    }

    @PostMapping
    public WebhookAckView receive(
            @RequestBody(required = false) byte[] body,
            @RequestHeader(name = "Gateway-Signature", required = false) String signature
    ) {
        byte[] raw = Objects.requireNonNullElseGet(body, () -> new byte[0]);
        return PaymentViewMapper.toAckView(webhooks.receive(raw, signature));
    }
}
