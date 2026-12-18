package com.example.billing.application;

/**
 * Reads the raw webhook body into text fields; an unreadable body or a non-object fails with {@code VALIDATION body}.
 */
public interface WebhookPayloadReader {

    WebhookPayload read(byte[] body);
}
