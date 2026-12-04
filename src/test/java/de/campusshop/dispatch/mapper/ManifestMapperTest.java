package de.campusshop.dispatch.mapper;

import de.campusshop.dispatch.dto.ParcelCharge;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.dto.TariffResponse;
import de.campusshop.dispatch.model.RatedParcel;
import de.campusshop.dispatch.model.Rating;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ManifestMapperTest {

    private final ManifestMapper mapper = new ManifestMapper();

    private final Tariff standard = new Tariff("TRF-1", "Standard", new BigDecimal("4.50"),
            new BigDecimal("1.20"), new BigDecimal("0.10"));

    private final ShipmentItem item = new ShipmentItem("ref-1", "man-1", "car-1", LocalDate.parse("2026-11-20"),
            Instant.parse("2026-11-20T09:15:00Z"), ShipmentState.REGISTERED, 2, new BigDecimal("8.25"),
            "manifests/car-1/ref-1.json");

    @Test
    void tariffResponseMapsToInternalTariff() {
        Tariff t = mapper.toTariff(new TariffResponse("TRF-1", "Standard", new BigDecimal("4.50"),
                new BigDecimal("1.20"), new BigDecimal("0.10"), 2));
        assertThat(t).isEqualTo(standard); // transitDays is dropped on purpose
    }

    @Test
    void ratedParcelCarriesTariffFieldsAndCharge() {
        ParcelCharge pc = mapper.toParcelCharge(
                new RatedParcel(1, "TRF-1", new BigDecimal("2.5"), standard, new BigDecimal("8.25")));
        assertThat(pc.parcelNo()).isEqualTo(1);
        assertThat(pc.serviceName()).isEqualTo("Standard");
        assertThat(pc.baseFee()).isEqualByComparingTo("4.50");
        assertThat(pc.charge()).isEqualByComparingTo("8.25");
        assertThat(pc.rating()).isEqualTo(Rating.RATED);
    }

    @Test
    void unratedParcelHasNullTariffFieldsButKeepsCodeAndWeight() {
        ParcelCharge pc = mapper.toParcelCharge(new RatedParcel(2, "TRF-350", new BigDecimal("1.0"), null, null));
        assertThat(pc.parcelNo()).isEqualTo(2);
        assertThat(pc.tariffCode()).isEqualTo("TRF-350");
        assertThat(pc.weightKg()).isEqualByComparingTo("1.0");
        assertThat(pc.serviceName()).isNull();
        assertThat(pc.baseFee()).isNull();
        assertThat(pc.pricePerKg()).isNull();
        assertThat(pc.fuelSurchargeRate()).isNull();
        assertThat(pc.charge()).isNull();
        assertThat(pc.rating()).isEqualTo(Rating.UNRATED);
    }

    @Test
    void recordHasItemFieldsAndParcelsInOrder() {
        ShipmentRecord r = mapper.toRecord(item, List.of(
                new RatedParcel(1, "TRF-1", new BigDecimal("2.5"), standard, new BigDecimal("8.25")),
                new RatedParcel(2, "TRF-350", new BigDecimal("1.0"), null, null)));
        assertThat(r.shipmentRef()).isEqualTo("ref-1");
        assertThat(r.manifestNo()).isEqualTo("man-1");
        assertThat(r.carrierId()).isEqualTo("car-1");
        assertThat(r.manifestKey()).isEqualTo("manifests/car-1/ref-1.json");
        assertThat(r.totalCharge()).isEqualByComparingTo("8.25");
        assertThat(r.parcels()).extracting(ParcelCharge::parcelNo).containsExactly(1, 2);
        assertThat(r.parcels()).extracting(ParcelCharge::rating).containsExactly(Rating.RATED, Rating.UNRATED);
    }

    @Test
    void summaryIsTheItemWithoutParcels() {
        ShipmentSummary s = mapper.toSummary(item);
        assertThat(s).isEqualTo(new ShipmentSummary("ref-1", "man-1", "car-1", LocalDate.parse("2026-11-20"),
                Instant.parse("2026-11-20T09:15:00Z"), ShipmentState.REGISTERED, 2, new BigDecimal("8.25"),
                "manifests/car-1/ref-1.json"));
    }
}
