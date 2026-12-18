package com.example.billing.application;

import com.example.billing.domain.GatewayChargeEvent;
import java.time.Clock;

/**
 * Receives a gateway webhook: signature over the raw body first, then the body fields, then the event itself.
 */
public class WebhookService {

    private final WebhookSignatureVerifier verifier;
    private final WebhookPayloadReader reader;
    private final WebhookProcessing processing;
    private final Clock clock;

    public WebhookService(
            WebhookSignatureVerifier verifier,
            WebhookPayloadReader reader,
            WebhookProcessing processing,
            Clock clock
    ) {
        this.verifier = verifier;
        this.reader = reader;
        this.processing = processing;
        this.clock = clock;
    }

    public WebhookAck receive(byte[] body, String signatureHeader) {
        verifier.verify(signatureHeader, body);
        GatewayChargeEvent event = WebhookEventValidator.validate(reader.read(body));
        return new WebhookAck(event.eventId(), processing.process(event, clock.instant()));
    }
}
