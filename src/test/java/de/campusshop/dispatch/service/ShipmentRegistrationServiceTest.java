package de.campusshop.dispatch.service;

import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.dto.CarrierDto;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ParcelCharge;
import de.campusshop.dispatch.dto.ParcelDto;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Rating;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.model.Tariff;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link ShipmentRegistrationService} with <b>mocked</b> repository, archive and
 * tariff client. Cover the success path, the UNRATED path, the duplicate path and the clean-up when
 * the DynamoDB write fails. The mocks are wired for you below.
 */
@ExtendWith(MockitoExtension.class)
class ShipmentRegistrationServiceTest {

    @Mock
    private ShipmentRepository shipments;
    @Mock
    private ManifestArchive archive;
    @Mock
    private TariffClient tariffClient;

    private ShipmentRegistrationService service;

    private final Clock clock = Clock.fixed(Instant.parse("2026-11-20T09:15:00Z"), ZoneOffset.UTC);

    @BeforeEach
    void setUp() {
        service = new ShipmentRegistrationService(shipments, archive, tariffClient, new ChargeCalculator(),
                new ManifestMapper(), clock);
    }

    // --- helpers ---

    private static final String CARRIER = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b";
    private static final byte[] RAW = "{\"raw\":\"bytes as sent\"}".getBytes(StandardCharsets.UTF_8);

    private static final Tariff TRF_1 = new Tariff("TRF-1", "Standard", new BigDecimal("4.50"),
            new BigDecimal("1.20"), new BigDecimal("0.10"));
    private static final Tariff TRF_2 = new Tariff("TRF-2", "Express", new BigDecimal("6.00"),
            new BigDecimal("2.00"), new BigDecimal("0.15"));

    private static DispatchManifest manifest(String manifestNo, ParcelDto... parcels) {
        return new DispatchManifest(manifestNo, new CarrierDto(CARRIER, "Campus Couriers", "ops@campus-couriers.example"),
                LocalDate.parse("2026-11-20"), "EDI-01", List.of(parcels));
    }

    private static ParcelDto parcel(String code, String kg) {
        return new ParcelDto(code, new BigDecimal(kg));
    }

    @Test
    void registersArchivesAndIndexesAShipment() {
        // TODO: stub tariffClient.findTariff(...), call register(...), assert the charges, the total and
        //       that archive.archive(...) and shipments.put(...) were called
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(TRF_1));
        when(tariffClient.findTariff("TRF-2")).thenReturn(Optional.of(TRF_2));

        ShipmentRecord record = service.register(manifest("m-1", parcel("TRF-1", "2.5"), parcel("TRF-2", "0.8")), RAW);

        assertThat(record.parcels()).extracting(ParcelCharge::charge)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("8.25"), new BigDecimal("8.74"));
        assertThat(record.totalCharge()).isEqualByComparingTo("16.99");
        assertThat(record.parcelCount()).isEqualTo(2);
        assertThat(record.state()).isEqualTo(ShipmentState.REGISTERED);
        assertThat(record.registeredAt()).isEqualTo(Instant.parse("2026-11-20T09:15:00Z")); // fixed clock
        assertThat(record.manifestKey()).isEqualTo("manifests/" + CARRIER + "/" + record.shipmentRef() + ".json");

        // raw bytes to s3, same key the item points at
        verify(archive).archive(record.manifestKey(), RAW);
        ArgumentCaptor<ShipmentItem> stored = ArgumentCaptor.forClass(ShipmentItem.class);
        verify(shipments).put(stored.capture());
        assertThat(stored.getValue().shipmentRef()).isEqualTo(record.shipmentRef());
        assertThat(stored.getValue().manifestKey()).isEqualTo(record.manifestKey());
        assertThat(stored.getValue().totalCharge()).isEqualByComparingTo("16.99");
        verify(archive, never()).remove(any());
    }

    @Test
    void archivesBeforePricingAndIndexesLast() {
        // spec 4.0 order: duplicate check -> s3 -> tariff -> dynamo
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(TRF_1));

        service.register(manifest("m-order", parcel("TRF-1", "1")), RAW);

        InOrder order = inOrder(shipments, archive, tariffClient);
        order.verify(shipments).manifestExists("m-order");
        order.verify(archive).archive(any(), eq(RAW));
        order.verify(tariffClient).findTariff("TRF-1");
        order.verify(shipments).put(any());
    }

    @Test
    void unknownTariffLeavesTheParcelUnrated() {
        // TODO: make tariffClient.findTariff(...) return Optional.empty() for one parcel and assert it is
        //       UNRATED, still counted in parcelCount and left out of totalCharge
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(TRF_1));
        when(tariffClient.findTariff("TRF-350")).thenReturn(Optional.empty());

        ShipmentRecord record = service.register(manifest("m-2", parcel("TRF-1", "2.5"), parcel("TRF-350", "1.0")), RAW);

        assertThat(record.parcelCount()).isEqualTo(2);
        assertThat(record.totalCharge()).isEqualByComparingTo("8.25"); // only the rated one
        ParcelCharge unrated = record.parcels().get(1);
        assertThat(unrated.parcelNo()).isEqualTo(2);
        assertThat(unrated.tariffCode()).isEqualTo("TRF-350");
        assertThat(unrated.weightKg()).isEqualByComparingTo("1.0");
        assertThat(unrated.rating()).isEqualTo(Rating.UNRATED);
        assertThat(unrated.charge()).isNull();
        assertThat(unrated.serviceName()).isNull();
        verify(shipments).put(any()); // registration still completes
    }

    @Test
    void tariffServiceDownMeansEveryParcelUnratedButStillRegistered() {
        when(tariffClient.findTariff(any())).thenReturn(Optional.empty());

        ShipmentRecord record = service.register(manifest("m-down", parcel("TRF-1", "1"), parcel("TRF-2", "2")), RAW);

        assertThat(record.parcels()).extracting(ParcelCharge::rating).containsOnly(Rating.UNRATED);
        assertThat(record.totalCharge()).isEqualByComparingTo("0.00");
        assertThat(record.totalCharge().scale()).isEqualTo(2); // 0.00 not 0
        assertThat(record.parcelCount()).isEqualTo(2);
    }

    @Test
    void duplicateManifestIsRejectedBeforeAnythingIsWritten() {
        // TODO: stub shipments.manifestExists(...) = true, expect DuplicateManifestException and verify
        //       that nothing was archived or put
        when(shipments.manifestExists("m-dup")).thenReturn(true);

        assertThatThrownBy(() -> service.register(manifest("m-dup", parcel("TRF-1", "1")), RAW))
                .isInstanceOf(DuplicateManifestException.class);

        verifyNoInteractions(archive, tariffClient);
        verify(shipments, never()).put(any());
    }

    @Test
    void failedIndexWriteRemovesTheArchivedManifest() {
        // TODO: make shipments.put(...) throw and verify archive.remove(...) with the archived key
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(TRF_1));
        RuntimeException dynamoDown = new RuntimeException("DynamoDB unavailable");
        doThrow(dynamoDown).when(shipments).put(any());

        assertThatThrownBy(() -> service.register(manifest("m-fail", parcel("TRF-1", "1")), RAW))
                .isSameAs(dynamoDown); // original error -> 500

        // the archived key is the one removed
        ArgumentCaptor<String> archivedKey = ArgumentCaptor.forClass(String.class);
        verify(archive).archive(archivedKey.capture(), eq(RAW));
        verify(archive).remove(archivedKey.getValue());
    }

    @Test
    void cleanUpFailureStillThrowsTheOriginalError() {
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(TRF_1));
        RuntimeException dynamoDown = new RuntimeException("DynamoDB unavailable");
        doThrow(dynamoDown).when(shipments).put(any());
        doThrow(new RuntimeException("S3 unavailable too")).when(archive).remove(any());

        assertThatThrownBy(() -> service.register(manifest("m-fail2", parcel("TRF-1", "1")), RAW))
                .isSameAs(dynamoDown)
                .satisfies(e -> assertThat(e.getSuppressed()).hasSize(1));
    }

    @Test
    void failedArchiveWritesNothingAndPricesNothing() {
        doThrow(new RuntimeException("S3 unavailable")).when(archive).archive(any(), any());

        assertThatThrownBy(() -> service.register(manifest("m-s3", parcel("TRF-1", "1")), RAW))
                .hasMessage("S3 unavailable");

        verifyNoInteractions(tariffClient);
        verify(shipments, never()).put(any());
        verify(archive, never()).remove(any()); // nothing to clean up
    }
}
