package com.paystream.common.valueobject;

import com.paystream.common.exception.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Currency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Comprehensive unit tests for the Fowler-compliant Money Value Object.
 * Verifies arithmetic correctness, immutability, ISO-4217 validation, and domain invariants.
 */
@DisplayName("Money Value Object Tests")
class MoneyValueObjectTest {

    // -------------------------------------------------------------------------
    // Factory method tests
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Money.of creates correct amount and normalized uppercase currency")
    void of_createsCorrect() {
        Money m = Money.of(100_000L, "inr");
        assertThat(m.toMinorUnits()).isEqualTo(100_000L);
        assertThat(m.getAmount()).isEqualTo(100_000L);
        assertThat(m.getCurrency()).isEqualTo("INR");
        assertThat(m.getCurrencyCode()).isEqualTo("INR");
        assertThat(m.getCurrencyInstance()).isEqualTo(Currency.getInstance("INR"));
    }

    @Test
    @DisplayName("Money.zero creates 0-value instance")
    void zero_createsZeroAmount() {
        Money zero = Money.zero("USD");
        assertThat(zero.toMinorUnits()).isZero();
        assertThat(zero.isZero()).isTrue();
        assertThat(zero.getCurrency()).isEqualTo("USD");
    }

    @Test
    @DisplayName("fromMinorUnits aliases of()")
    void fromMinorUnits_createsMatchingInstance() {
        Money a = Money.of(500L, "EUR");
        Money b = Money.fromMinorUnits(500L, "EUR");
        assertThat(a).isEqualTo(b);
    }

    @Test
    @DisplayName("ofNonNegative succeeds for zero and positive amounts")
    void ofNonNegative_succeedsForValidAmounts() {
        assertThat(Money.ofNonNegative(0L, "USD").isZero()).isTrue();
        assertThat(Money.ofNonNegative(100L, "USD").isPositive()).isTrue();
    }

    @Test
    @DisplayName("ofNonNegative throws ValidationException for negative amounts")
    void ofNonNegative_throwsOnNegative() {
        assertThatThrownBy(() -> Money.ofNonNegative(-1L, "INR"))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Money amount cannot be negative");
    }

    // -------------------------------------------------------------------------
    // Arithmetic & Immutability tests
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("add() returns new Money with summed amount and preserves immutability")
    void add_returnsNewInstanceAndPreservesImmutability() {
        Money a = Money.of(100L, "INR");
        Money b = Money.of(50L, "INR");
        Money result = a.add(b);

        assertThat(result.toMinorUnits()).isEqualTo(150L);
        assertThat(a.toMinorUnits()).isEqualTo(100L); // original instance unchanged
        assertThat(b.toMinorUnits()).isEqualTo(50L);  // original instance unchanged
    }

    @Test
    @DisplayName("subtract() returns correct difference with same currency")
    void subtract_returnsDifference() {
        Money a = Money.of(100_000L, "INR");
        Money b = Money.of(40_000L, "INR");
        assertThat(a.subtract(b).toMinorUnits()).isEqualTo(60_000L);
    }

    @Test
    @DisplayName("subtract() supports signed difference for accounting/ledger entries")
    void subtract_supportsSignedDifference() {
        Money a = Money.of(10L, "INR");
        Money b = Money.of(20L, "INR");
        Money result = a.subtract(b);
        assertThat(result.toMinorUnits()).isEqualTo(-10L);
        assertThat(result.isNegative()).isTrue();
    }

    @Test
    @DisplayName("subtractNonNegative() throws when result would be negative")
    void subtractNonNegative_throwsWhenResultGoesNegative() {
        Money a = Money.of(10L, "INR");
        Money b = Money.of(20L, "INR");
        assertThatThrownBy(() -> a.subtractNonNegative(b))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Subtraction would produce negative money");
    }

    @Test
    @DisplayName("multiply() correctly scales by integer factor")
    void multiply_scalesCorrectly() {
        Money a = Money.of(250L, "USD");
        assertThat(a.multiply(4).toMinorUnits()).isEqualTo(1000L);
    }

    @Test
    @DisplayName("abs() and negate() return correct signs")
    void absAndNegate_workCorrectly() {
        Money positive = Money.of(500L, "USD");
        Money negative = Money.of(-500L, "USD");

        assertThat(negative.abs()).isEqualTo(positive);
        assertThat(positive.negate()).isEqualTo(negative);
        assertThat(negative.negate()).isEqualTo(positive);
    }

    // -------------------------------------------------------------------------
    // Percentage & Basis points tests
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("percentage() computes exact percent and edge cases")
    void percentage_computesCorrectly() {
        Money amount = Money.of(100_000L, "INR");

        assertThat(amount.percentage(1).toMinorUnits()).isEqualTo(1_000L);
        assertThat(amount.percentage(0).toMinorUnits()).isZero();
        assertThat(amount.percentage(100).toMinorUnits()).isEqualTo(100_000L);
    }

    @Test
    @DisplayName("percentage() out of 0..100 range throws ValidationException")
    void percentage_outOfRange_throwsValidationException() {
        Money amount = Money.of(100_000L, "INR");
        assertThatThrownBy(() -> amount.percentage(-1))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Percentage must be between 0 and 100");
        assertThatThrownBy(() -> amount.percentage(101))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Percentage must be between 0 and 100");
    }

    @Test
    @DisplayName("basisPoints() computes fractional percentages (100 bps = 1%)")
    void basisPoints_computesCorrectly() {
        Money amount = Money.of(100_000L, "INR"); // Rs. 1000
        Money onePercent = amount.basisPoints(100); // 100 bps = 1%
        assertThat(onePercent.toMinorUnits()).isEqualTo(1_000L);

        Money halfPercent = amount.percentageOfBasisPoints(50); // 50 bps = 0.5%
        assertThat(halfPercent.toMinorUnits()).isEqualTo(500L);
    }

    @Test
    @DisplayName("basisPoints() throws for negative basis points")
    void basisPoints_negativeThrows() {
        Money amount = Money.of(100_000L, "INR");
        assertThatThrownBy(() -> amount.basisPoints(-10))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Basis points cannot be negative");
    }

    // -------------------------------------------------------------------------
    // Comparison & Predicate tests
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("isPositive, isZero, and isNegative evaluate edge cases correctly")
    void predicates_evaluateCorrectly() {
        assertThat(Money.of(1L, "INR").isPositive()).isTrue();
        assertThat(Money.of(1L, "INR").isZero()).isFalse();
        assertThat(Money.of(1L, "INR").isNegative()).isFalse();

        assertThat(Money.of(0L, "INR").isPositive()).isFalse();
        assertThat(Money.of(0L, "INR").isZero()).isTrue();
        assertThat(Money.of(0L, "INR").isNegative()).isFalse();

        assertThat(Money.of(-1L, "INR").isPositive()).isFalse();
        assertThat(Money.of(-1L, "INR").isZero()).isFalse();
        assertThat(Money.of(-1L, "INR").isNegative()).isTrue();
    }

    @Test
    @DisplayName("isGreaterThan, isLessThan, and compareTo compare amounts correctly")
    void comparisons_workCorrectly() {
        Money large = Money.of(200L, "INR");
        Money small = Money.of(100L, "INR");
        Money equal = Money.of(200L, "INR");

        assertThat(large.isGreaterThan(small)).isTrue();
        assertThat(small.isLessThan(large)).isTrue();
        assertThat(large.isGreaterThanOrEqualTo(equal)).isTrue();
        assertThat(small.isLessThanOrEqualTo(large)).isTrue();
        assertThat(large.compareTo(small)).isPositive();
        assertThat(small.compareTo(large)).isNegative();
        assertThat(large.compareTo(equal)).isZero();
    }

    // -------------------------------------------------------------------------
    // Validation tests
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Currency mismatch throws ValidationException across all operations")
    void currencyMismatch_throwsValidationException() {
        Money inr = Money.of(100L, "INR");
        Money usd = Money.of(100L, "USD");

        assertThatThrownBy(() -> inr.add(usd))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Currency mismatch");

        assertThatThrownBy(() -> inr.subtract(usd))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Currency mismatch");

        assertThatThrownBy(() -> inr.compareTo(usd))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Currency mismatch");
    }

    @Test
    @DisplayName("Invalid or blank currency code throws ValidationException")
    void invalidCurrency_throwsValidationException() {
        assertThatThrownBy(() -> Money.of(100L, "XYZ"))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Invalid ISO-4217 currency code");

        assertThatThrownBy(() -> Money.of(100L, ""))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Currency code must not be blank");

        assertThatThrownBy(() -> Money.of(100L, null))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Currency code must not be blank");
    }

    // -------------------------------------------------------------------------
    // Object overrides tests
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("equals() and hashCode() are value-based not reference-based")
    void equalsAndHashCode_areValueBased() {
        Money a = Money.of(500L, "INR");
        Money b = Money.of(500L, "INR");
        Money c = Money.of(501L, "INR");
        Money d = Money.of(500L, "USD");

        assertThat(a).isEqualTo(b);
        assertThat(a.hashCode()).isEqualTo(b.hashCode());

        assertThat(a).isNotEqualTo(c);
        assertThat(a).isNotEqualTo(d);
        assertThat(a).isNotEqualTo("500 INR");
    }

    @Test
    @DisplayName("toString() formats as '<amount> <currency>'")
    void toString_formatsCorrectly() {
        assertThat(Money.of(100_000L, "INR").toString()).isEqualTo("100000 INR");
    }
}
