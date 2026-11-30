package com.paystream.common.valueobject;

import com.paystream.common.exception.ValidationException;

import java.io.Serializable;
import java.util.Currency;
import java.util.Objects;

/**
 * Immutable monetary value object based on Martin Fowler's Money pattern.
 * All amounts are stored in the currency's <em>minor unit</em> (e.g. paise for INR,
 * cents for USD). Floating-point arithmetic (float, double) is never used — the underlying
 * representation is a {@code long}, which eliminates IEEE-754 rounding errors.
 *
 * <p>Invariants:
 * <ul>
 *   <li>Amount is represented in integer minor units (never floating point).</li>
 *   <li>Currency is always a valid ISO-4217 code, normalized to uppercase.</li>
 *   <li>Operations between two {@code Money} instances require identical currencies.</li>
 *   <li>Instances are completely immutable and thread-safe.</li>
 * </ul>
 *
 * <p>Example usage:
 * <pre>
 *   Money amount = Money.of(100_000L, "INR");          // Rs. 1,000.00
 *   Money fee    = amount.percentage(1);                // Rs. 10.00 (1%)
 *   Money feeBps = amount.basisPoints(100);             // Rs. 10.00 (100 bps = 1%)
 *   Money net    = amount.subtract(fee);                // Rs. 990.00
 * </pre>
 */
public final class Money implements Comparable<Money>, Serializable {

    private static final long serialVersionUID = 1L;

    private final long amount;       // minor units — e.g. 100000 paise = Rs. 1000
    private final String currency;   // ISO-4217 uppercase — e.g. "INR", "USD"

    private Money(long amount, String currency) {
        this.amount = amount;
        this.currency = currency;
    }

    // -------------------------------------------------------------------------
    // Factory methods
    // -------------------------------------------------------------------------

    /**
     * Creates a {@code Money} instance with the specified minor units and currency.
     * Supports signed values (positive, zero, negative for ledger/accounting entries).
     */
    public static Money of(long minorUnits, String currencyCode) {
        validateCurrency(currencyCode);
        return new Money(minorUnits, currencyCode.toUpperCase());
    }

    /**
     * Creates a {@code Money} instance, enforcing that the amount must be non-negative.
     * Useful for wallet balances, transaction payments, and price declarations.
     */
    public static Money ofNonNegative(long minorUnits, String currencyCode) {
        validateCurrency(currencyCode);
        if (minorUnits < 0) {
            throw new ValidationException("Money amount cannot be negative: " + minorUnits);
        }
        return new Money(minorUnits, currencyCode.toUpperCase());
    }

    /**
     * Creates a zero-value {@code Money} instance for the given currency.
     */
    public static Money zero(String currencyCode) {
        return of(0L, currencyCode);
    }

    /**
     * Factory alias matching {@link #of(long, String)}.
     */
    public static Money fromMinorUnits(long minorUnits, String currencyCode) {
        return of(minorUnits, currencyCode);
    }

    // -------------------------------------------------------------------------
    // Arithmetic — all operations return new instances (immutability)
    // -------------------------------------------------------------------------

    /**
     * Returns a new {@code Money} whose value is {@code (this + other)}.
     *
     * @throws ValidationException if currencies do not match
     */
    public Money add(Money other) {
        assertSameCurrency(other);
        return new Money(this.amount + other.amount, this.currency);
    }

    /**
     * Returns a new {@code Money} whose value is {@code (this - other)}.
     *
     * @throws ValidationException if currencies do not match
     */
    public Money subtract(Money other) {
        assertSameCurrency(other);
        return new Money(this.amount - other.amount, this.currency);
    }

    /**
     * Returns a new {@code Money} whose value is {@code (this - other)},
     * enforcing that the result cannot be negative.
     *
     * @throws ValidationException if currencies do not match or if result would be negative
     */
    public Money subtractNonNegative(Money other) {
        assertSameCurrency(other);
        if (other.amount > this.amount) {
            throw new ValidationException(
                    String.format("Subtraction would produce negative money: %d - %d", this.amount, other.amount));
        }
        return new Money(this.amount - other.amount, this.currency);
    }

    /**
     * Multiplies this money amount by an integer scalar factor.
     */
    public Money multiply(long factor) {
        return new Money(this.amount * factor, this.currency);
    }

    /**
     * Returns {@code percent}% of this amount, truncated to the minor unit.
     * e.g. {@code Money.of(100_000, "INR").percentage(1)} = 1000 paise = Rs. 10.
     *
     * @param percent percentage between 0 and 100 inclusive
     */
    public Money percentage(int percent) {
        if (percent < 0 || percent > 100) {
            throw new ValidationException("Percentage must be between 0 and 100, got: " + percent);
        }
        return new Money((this.amount * percent) / 100L, this.currency);
    }

    /**
     * Returns a percentage of this amount expressed in basis points (1 bp = 0.01% = 1/10000).
     * e.g. 100 bps = 1.00%, 250 bps = 2.50%.
     * Truncates fractional minor units.
     */
    public Money basisPoints(int basisPoints) {
        if (basisPoints < 0) {
            throw new ValidationException("Basis points cannot be negative, got: " + basisPoints);
        }
        return new Money((this.amount * basisPoints) / 10000L, this.currency);
    }

    /**
     * Alias for {@link #basisPoints(int)}.
     */
    public Money percentageOfBasisPoints(int basisPoints) {
        return basisPoints(basisPoints);
    }

    /**
     * Returns the absolute value of this money instance.
     */
    public Money abs() {
        return new Money(Math.abs(this.amount), this.currency);
    }

    /**
     * Returns the negated value of this money instance.
     */
    public Money negate() {
        return new Money(-this.amount, this.currency);
    }

    // -------------------------------------------------------------------------
    // Comparison & Predicates
    // -------------------------------------------------------------------------

    public boolean isPositive() {
        return amount > 0;
    }

    public boolean isZero() {
        return amount == 0;
    }

    public boolean isNegative() {
        return amount < 0;
    }

    public boolean isGreaterThan(Money other) {
        assertSameCurrency(other);
        return this.amount > other.amount;
    }

    public boolean isLessThan(Money other) {
        assertSameCurrency(other);
        return this.amount < other.amount;
    }

    public boolean isGreaterThanOrEqualTo(Money other) {
        assertSameCurrency(other);
        return this.amount >= other.amount;
    }

    public boolean isLessThanOrEqualTo(Money other) {
        assertSameCurrency(other);
        return this.amount <= other.amount;
    }

    @Override
    public int compareTo(Money other) {
        assertSameCurrency(other);
        return Long.compare(this.amount, other.amount);
    }

    // -------------------------------------------------------------------------
    // Accessors
    // -------------------------------------------------------------------------

    public long toMinorUnits() {
        return amount;
    }

    public long getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public String getCurrencyCode() {
        return currency;
    }

    public Currency getCurrencyInstance() {
        return Currency.getInstance(currency);
    }

    // -------------------------------------------------------------------------
    // Validation helpers
    // -------------------------------------------------------------------------

    private static void validateCurrency(String currencyCode) {
        if (currencyCode == null || currencyCode.isBlank()) {
            throw new ValidationException("Currency code must not be blank");
        }
        try {
            Currency.getInstance(currencyCode.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ValidationException("Invalid ISO-4217 currency code: " + currencyCode);
        }
    }

    private void assertSameCurrency(Money other) {
        if (!this.currency.equals(other.currency)) {
            throw new ValidationException(
                    String.format("Currency mismatch: cannot operate on %s and %s", this.currency, other.currency));
        }
    }

    // -------------------------------------------------------------------------
    // Object overrides
    // -------------------------------------------------------------------------

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Money money)) return false;
        return amount == money.amount && Objects.equals(currency, money.currency);
    }

    @Override
    public int hashCode() {
        return Objects.hash(amount, currency);
    }

    @Override
    public String toString() {
        return amount + " " + currency;
    }
}
