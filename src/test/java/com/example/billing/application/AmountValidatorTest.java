package com.example.billing.application;

import static com.example.billing.application.PaymentServiceTest.assertRefusal;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.example.billing.domain.Money;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("risk-money")
class AmountValidatorTest {

    @ParameterizedTest(name = "AC-26 (a): amount \"{0}\" is refused")
    @ValueSource(strings = {"", "   ", "0.00", "-0.00", "-1.00", "30.001", "abc", "1E+20000000", "1E-20000000",
            "1E+2147483647", "0E+20000000", "1000000000000.00", "1e13"})
    @Tag("risk-input-cost")
    @Tag("risk-storage")
    @DisplayName("AC-26 (a): non-positive, over-precise, unreadable and wider than NUMERIC(14, 2) amounts are refused")
    void refusesAmount(String raw) {
        assertTimeoutPreemptively(Duration.ofSeconds(1),
                () -> assertRefusal("VALIDATION", "amount", () -> AmountValidator.requirePositiveAmount(raw, "amount")));
    }

    @Test
    @DisplayName("AC-26 (a): an absent amount and one longer than 64 characters are refused")
    void refusesMissingAndLongAmount() {
        assertRefusal("VALIDATION", "amount", () -> AmountValidator.requirePositiveAmount(null, "amount"));
        assertRefusal("VALIDATION", "amount", () -> AmountValidator.requirePositiveAmount("1" + "0".repeat(64), "amount"));
    }

    @ParameterizedTest(name = "AC-26 (a): amount \"{0}\" is accepted")
    @ValueSource(strings = {"0.01", " 30 ", "30.0", "30.00", "999999999999.99", "3E+1", "0.0100"})
    @DisplayName("AC-26 (a): positive amounts with up to twelve integer and two fraction digits are accepted")
    void acceptsAmount(String raw) {
        Money expected = Money.ofDecimal(new BigDecimal(raw.trim()));

        assertEquals(expected, AmountValidator.requirePositiveAmount(raw, "amount"));
    }
}
