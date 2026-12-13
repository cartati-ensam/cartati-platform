package com.cartati.common.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Objects;

/**
 * An amount of money, stored as an integer number of cents ("minor units").
 *
 * <p>Rules (cahier §5.1): cents (long) in messages and databases, BigDecimal in
 * calculations, NEVER double/float. That is why there is no factory taking a double.
 *
 * <pre>
 *   Money.mad(1250)                                   → 12.50 MAD
 *   Money.of(new BigDecimal("12.50"), "MAD")          → 1250 cents
 *   Money.of(new BigDecimal("12.505"), "MAD")         → ArithmeticException (too many decimals)
 *   Money.of(new BigDecimal("12.505"), "MAD", RoundingMode.HALF_EVEN) → 1250 cents
 * </pre>
 *
 * Amounts can be negative (a ledger movement, a difference in reconciliation).
 * Checking "amount ≥ 1" for a payment request is the job of DTO validation.
 */
public record Money(long amountMinor, Currency currency) implements Comparable<Money> {

    public static final String MAD = "MAD";

    public Money {
        Objects.requireNonNull(currency, "currency");
        if (currency.getDefaultFractionDigits() < 0) {
            throw new IllegalArgumentException("Currency without minor units: " + currency);
        }
    }

    // ── Factories ───────────────────────────────────────────────────────────

    /** From cents, e.g. {@code ofMinor(1250, "MAD")} = 12.50 MAD. */
    public static Money ofMinor(long amountMinor, String currencyCode) {
        return new Money(amountMinor, Currency.getInstance(currencyCode));
    }

    /** From cents in Moroccan dirhams, the project's default currency. */
    public static Money mad(long amountMinor) {
        return ofMinor(amountMinor, MAD);
    }

    public static Money zero(String currencyCode) {
        return ofMinor(0, currencyCode);
    }

    /**
     * From a decimal amount, EXACT: refuses an amount with more decimals than the
     * currency allows (12.505 MAD), instead of silently losing money.
     *
     * @throws ArithmeticException if rounding would be needed
     */
    public static Money of(BigDecimal amount, String currencyCode) {
        return of(amount, currencyCode, RoundingMode.UNNECESSARY);
    }

    /** From a decimal amount, rounded to the currency's minor unit with the given mode. */
    public static Money of(BigDecimal amount, String currencyCode, RoundingMode rounding) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(rounding, "rounding");
        Currency currency = Currency.getInstance(currencyCode);
        BigDecimal minor = amount
                .setScale(currency.getDefaultFractionDigits(), rounding)
                .movePointRight(currency.getDefaultFractionDigits());
        return new Money(minor.longValueExact(), currency);
    }

    // ── Conversion ──────────────────────────────────────────────────────────

    /** 1250 MAD cents → 12.50 (scale = the currency's fraction digits). */
    public BigDecimal toBigDecimal() {
        return BigDecimal.valueOf(amountMinor, currency.getDefaultFractionDigits());
    }

    public String currencyCode() {
        return currency.getCurrencyCode();
    }

    // ── Arithmetic (same currency only, overflow detected) ─────────────────

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.addExact(amountMinor, other.amountMinor), currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.subtractExact(amountMinor, other.amountMinor), currency);
    }

    /** E.g. a fee of 1.5 %: {@code amount.multiply(new BigDecimal("0.015"), RoundingMode.HALF_EVEN)}. */
    public Money multiply(BigDecimal factor, RoundingMode rounding) {
        Objects.requireNonNull(factor, "factor");
        Objects.requireNonNull(rounding, "rounding");
        BigDecimal result = BigDecimal.valueOf(amountMinor).multiply(factor).setScale(0, rounding);
        return new Money(result.longValueExact(), currency);
    }

    public Money negate() {
        return new Money(Math.negateExact(amountMinor), currency);
    }

    // ── Comparisons ─────────────────────────────────────────────────────────

    public boolean isZero() {
        return amountMinor == 0;
    }

    public boolean isPositive() {
        return amountMinor > 0;
    }

    public boolean isNegative() {
        return amountMinor < 0;
    }

    public boolean isGreaterThan(Money other) {
        return compareTo(other) > 0;
    }

    public boolean isLessThan(Money other) {
        return compareTo(other) < 0;
    }

    @Override
    public int compareTo(Money other) {
        requireSameCurrency(other);
        return Long.compare(amountMinor, other.amountMinor);
    }

    private void requireSameCurrency(Money other) {
        Objects.requireNonNull(other, "other");
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException(
                    "Currency mismatch: " + currency + " vs " + other.currency);
        }
    }

    /** "12.50 MAD". For logs and debugging, not for parsing. */
    @Override
    public String toString() {
        return toBigDecimal().toPlainString() + " " + currency.getCurrencyCode();
    }
}
