package de.campusshop.dispatch.service;

import de.campusshop.dispatch.model.Tariff;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Prices one parcel: {@code (baseFee + pricePerKg × weightKg) × (1 + fuelSurchargeRate)}, rounded
 * half-up to two decimals.
 *
 * <p>TODO (student): implement {@link #charge} — see CW2 spec §3.3.
 */
@Component
public class ChargeCalculator {

    public BigDecimal charge(Tariff tariff, BigDecimal weightKg) {
        // TODO: implement
        // (base + perKg * kg) * (1 + surcharge), BigDecimal so no penny drift
        BigDecimal beforeFuel = tariff.baseFee().add(tariff.pricePerKg().multiply(weightKg));

        // 0.10 surcharge -> times 1.10
        BigDecimal fuelFactor = BigDecimal.ONE.add(tariff.fuelSurchargeRate());

        // round once, at the end. check: (4.50 + 3.00) * 1.10 = 8.25
        return beforeFuel.multiply(fuelFactor).setScale(2, RoundingMode.HALF_UP);
    }
}
