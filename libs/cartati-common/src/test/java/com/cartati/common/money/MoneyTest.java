package com.cartati.common.money;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MoneyTest {

    // ── Decimal amount ↔ cents ─────────────────────────────────────────────

    @Test
    void decimal_amount_becomes_cents() {
        assertEquals(1250, Money.of(new BigDecimal("12.50"), "MAD").amountMinor());
        assertEquals(1250, Money.of(new BigDecimal("12.5"), "MAD").amountMinor());
        assertEquals(1200, Money.of(new BigDecimal("12"), "MAD").amountMinor());
        assertEquals(1, Money.of(new BigDecimal("0.01"), "MAD").amountMinor());
    }

    @Test
    void cents_become_decimal_amount_with_two_decimals() {
        assertEquals(new BigDecimal("12.50"), Money.mad(1250).toBigDecimal());
        assertEquals(new BigDecimal("0.10"), Money.mad(10).toBigDecimal());
        assertEquals("12.50 MAD", Money.mad(1250).toString());
    }

    @Test
    void the_classic_double_bug_does_not_happen() {
        // 0.1 + 0.2 = 0.30000000000000004 with double
        Money sum = Money.of(new BigDecimal("0.10"), "MAD").plus(Money.of(new BigDecimal("0.20"), "MAD"));
        assertEquals(new BigDecimal("0.30"), sum.toBigDecimal());
    }

    // ── Rounding ────────────────────────────────────────────────────────────

    @Test
    void too_many_decimals_are_refused_by_default() {
        assertThrows(ArithmeticException.class, () -> Money.of(new BigDecimal("12.505"), "MAD"));
    }

    @Test
    void explicit_rounding_half_even() {
        assertEquals(1250, Money.of(new BigDecimal("12.505"), "MAD", RoundingMode.HALF_EVEN).amountMinor());
        assertEquals(1252, Money.of(new BigDecimal("12.515"), "MAD", RoundingMode.HALF_EVEN).amountMinor());
    }

    @Test
    void explicit_rounding_half_up_and_down() {
        assertEquals(1251, Money.of(new BigDecimal("12.505"), "MAD", RoundingMode.HALF_UP).amountMinor());
        assertEquals(1250, Money.of(new BigDecimal("12.509"), "MAD", RoundingMode.DOWN).amountMinor());
    }

    @Test
    void multiply_rounds_to_the_cent() {
        // 1.5 % of 33.33 MAD = 0.49995 → 0.50
        assertEquals(50, Money.mad(3333).multiply(new BigDecimal("0.015"), RoundingMode.HALF_EVEN).amountMinor());
    }

    // ── Arithmetic and safety ──────────────────────────────────────────────

    @Test
    void plus_and_minus() {
        assertEquals(Money.mad(1500), Money.mad(1000).plus(Money.mad(500)));
        assertEquals(Money.mad(-200), Money.mad(300).minus(Money.mad(500)));
        assertTrue(Money.mad(-200).isNegative());
    }

    @Test
    void different_currencies_cannot_be_mixed() {
        assertThrows(IllegalArgumentException.class, () -> Money.mad(100).plus(Money.ofMinor(100, "EUR")));
        assertThrows(IllegalArgumentException.class, () -> Money.mad(100).compareTo(Money.ofMinor(100, "EUR")));
    }

    @Test
    void overflow_is_detected() {
        assertThrows(ArithmeticException.class, () -> Money.mad(Long.MAX_VALUE).plus(Money.mad(1)));
    }

    @Test
    void comparisons() {
        assertTrue(Money.mad(500).isGreaterThan(Money.mad(499)));
        assertTrue(Money.mad(499).isLessThan(Money.mad(500)));
        assertTrue(Money.zero("MAD").isZero());
    }

    @Test
    void unknown_currency_is_refused() {
        assertThrows(IllegalArgumentException.class, () -> Money.ofMinor(100, "XYZ1"));
    }
}
