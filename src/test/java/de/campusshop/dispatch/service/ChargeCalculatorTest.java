package de.campusshop.dispatch.service;

import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Charge = (baseFee + pricePerKg * weightKg) * (1 + fuelSurchargeRate), half-up to 2dp (spec 3.3).
 */
class ChargeCalculatorTest {

    private final ChargeCalculator calculator = new ChargeCalculator();

    private static Tariff tariff(String baseFee, String perKg, String surcharge) {
        return new Tariff("TRF-X", "Standard", new BigDecimal(baseFee), new BigDecimal(perKg), new BigDecimal(surcharge));
    }

    @Test
    void specWorkedExampleTrf1() {
        // (4.50 + 1.20 * 2.5) * 1.10 = 7.50 * 1.10 = 8.25
        assertThat(calculator.charge(tariff("4.50", "1.20", "0.10"), new BigDecimal("2.5")))
                .isEqualByComparingTo("8.25");
    }

    @Test
    void specWorkedExampleTrf2NeedsRounding() {
        // (6.00 + 2.00 * 0.8) * 1.15 = 7.60 * 1.15 = 8.740 -> 8.74
        BigDecimal charge = calculator.charge(tariff("6.00", "2.00", "0.15"), new BigDecimal("0.8"));
        assertThat(charge).isEqualByComparingTo("8.74");
        assertThat(charge.scale()).isEqualTo(2);
    }

    @Test
    void roundsHalfUpNotHalfEven() {
        // 1.005 -> HALF_UP 1.01 (HALF_EVEN would give 1.00)
        assertThat(calculator.charge(tariff("1.00", "0", "0.005"), new BigDecimal("1")))
                .isEqualByComparingTo("1.01");
    }

    @Test
    void roundsOnlyAtTheEnd() {
        // 0.999 -> 1.00 (rounding 0.333 first would give 0.99)
        assertThat(calculator.charge(tariff("0", "0.333", "0"), new BigDecimal("3")))
                .isEqualByComparingTo("1.00");
    }

    @Test
    void zeroSurchargeIsJustBasePlusWeight() {
        assertThat(calculator.charge(tariff("3.00", "0.80", "0"), new BigDecimal("10")))
                .isEqualByComparingTo("11.00");
    }

    // ---- R1 boundary value analysis (ST portfolio): the "just past" side of each edge ----

    @Test
    void justBelowHalfRoundsDown() {
        // off point of the rounding tie: 1.00499 -> 1.00 (on point 1.005 -> 1.01 is above)
        assertThat(calculator.charge(tariff("1.00", "0", "0.00499"), new BigDecimal("1")))
                .isEqualByComparingTo("1.00");
    }

    @Test
    void smallestWeightIsPriced() {
        // (4.50 + 1.20 * 0.004) * 1.10 = 4.95528 -> 4.96
        // a tiny weight chosen so the answer changes if the weight were ignored (4.50 * 1.10 = 4.95)
        // or if the subtotal were rounded early (4.50 * 1.10 = 4.95): only "weight in, round once" gives 4.96
        assertThat(calculator.charge(tariff("4.50", "1.20", "0.10"), new BigDecimal("0.004")))
                .isEqualByComparingTo("4.96");
    }

    @Test
    void largeValuesStayExact() {
        // (4.50 + 1.20 * 10000) * 1.10 = 13204.95, written out in full (no 1.320495E+4)
        BigDecimal charge = calculator.charge(tariff("4.50", "1.20", "0.10"), new BigDecimal("10000"));
        assertThat(charge.toPlainString()).isEqualTo("13204.95");
    }

    @Test
    void negativeSurchargeIsNotRejected() {
        // spec says nothing about negative rates and nothing checks them:
        // (10.00 + 0) * (1 - 1.50) = -5.00, a negative charge. Documents a requirements gap.
        assertThat(calculator.charge(tariff("10.00", "0", "-1.50"), new BigDecimal("1")))
                .isEqualByComparingTo("-5.00");
    }
}
