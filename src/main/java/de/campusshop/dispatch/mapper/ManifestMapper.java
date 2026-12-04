package de.campusshop.dispatch.mapper;

import de.campusshop.dispatch.dto.ParcelCharge;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.dto.TariffResponse;
import de.campusshop.dispatch.model.RatedParcel;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.Tariff;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Converts between the external tariff JSON, the internal model and the response DTOs.
 *
 * <p>TODO (student): implement the four methods — see CW2 spec §2.2 for the response shapes.
 */
@Component
public class ManifestMapper {

    /** External tariff JSON to the internal {@link Tariff}. */
    public Tariff toTariff(TariffResponse response) {
        // TODO: implement
        // our own Tariff, not the external dto. transitDays isnt needed for pricing
        return new Tariff(
                response.tariffCode(),
                response.serviceName(),
                response.baseFee(),
                response.pricePerKg(),
                response.fuelSurchargeRate());
    }

    /** One priced parcel. For an UNRATED parcel all tariff fields and the charge are null. */
    public ParcelCharge toParcelCharge(RatedParcel parcel) {
        // TODO: implement
        Tariff tariff = parcel.tariff();

        // UNRATED: parcel is kept (spec 3.4), price fields are null (not 0)
        if (tariff == null) {
            return new ParcelCharge(
                    parcel.parcelNo(),
                    parcel.tariffCode(),
                    null,
                    parcel.weightKg(),
                    null,
                    null,
                    null,
                    null,
                    parcel.rating());
        }

        return new ParcelCharge(
                parcel.parcelNo(),
                parcel.tariffCode(),
                tariff.serviceName(),
                parcel.weightKg(),
                tariff.baseFee(),
                tariff.pricePerKg(),
                tariff.fuelSurchargeRate(),
                parcel.charge(),
                parcel.rating());
    }

    /** The full registration response: the stored item plus every priced parcel. */
    public ShipmentRecord toRecord(ShipmentItem item, List<RatedParcel> parcels) {
        // TODO: implement
        // keeps manifest order
        List<ParcelCharge> parcelCharges = parcels.stream()
                .map(this::toParcelCharge)
                .toList();

        return new ShipmentRecord(
                item.shipmentRef(),
                item.manifestNo(),
                item.carrierId(),
                item.dispatchDate(),
                item.registeredAt(),
                item.state(),
                item.parcelCount(),
                item.totalCharge(),
                item.manifestKey(),
                parcelCharges);
    }

    /** The stored item as returned by the read endpoints (no parcels). */
    public ShipmentSummary toSummary(ShipmentItem item) {
        // TODO: implement
        // dynamo doesnt store parcels, so the summary is the record minus parcels
        return new ShipmentSummary(
                item.shipmentRef(),
                item.manifestNo(),
                item.carrierId(),
                item.dispatchDate(),
                item.registeredAt(),
                item.state(),
                item.parcelCount(),
                item.totalCharge(),
                item.manifestKey());
    }
}
