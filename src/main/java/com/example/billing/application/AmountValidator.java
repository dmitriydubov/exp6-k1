package com.example.billing.application;

import com.example.billing.domain.Money;
import java.math.BigDecimal;

/**
 * Parses a positive monetary amount that fits {@code NUMERIC(14, 2)}; magnitude is checked before any rescaling.
 */
public final class AmountValidator {

    private static final int MAX_LENGTH = 64;
    private static final long MAX_INTEGER_DIGITS = 12;
    private static final int MAX_FRACTION_DIGITS = 2;

    private AmountValidator() {
    }

    public static Money requirePositiveAmount(String raw, String field) {
        BigDecimal parsed = parseDecimal(InputValidator.requireBounded(raw, MAX_LENGTH, field), field);
        requireColumnDigits(parsed, field);
        Money amount = Money.ofDecimal(parsed);
        if (!amount.isPositive()) {
            throw BillingException.invalid(field);
        }
        return amount;
    }

    private static BigDecimal parseDecimal(String trimmed, String field) {
        try {
            return new BigDecimal(trimmed);
        } catch (NumberFormatException ex) {
            throw BillingException.invalid(field, ex);
        }
    }

    private static void requireColumnDigits(BigDecimal parsed, String field) {
        long integerDigits = (long) parsed.precision() - parsed.scale();
        if (integerDigits > MAX_INTEGER_DIGITS || parsed.stripTrailingZeros().scale() > MAX_FRACTION_DIGITS) {
            throw BillingException.invalid(field);
        }
    }
}
