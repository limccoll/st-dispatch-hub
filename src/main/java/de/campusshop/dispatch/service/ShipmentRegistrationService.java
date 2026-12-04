package de.campusshop.dispatch.service;

import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ParcelDto;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.RatedParcel;
import de.campusshop.dispatch.model.Rating;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.model.Tariff;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ManifestKeys;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Registers a validated manifest. Dependencies are wired for you through constructor injection.
 *
 * <p>TODO (student): implement {@link #register} in the order of CW2 spec §4.0 — duplicate check,
 * archive in S3, price every parcel, index in DynamoDB, and remove the archived object again if the
 * DynamoDB write fails.
 */
@Service
public class ShipmentRegistrationService {

    private static final Logger log = LoggerFactory.getLogger(ShipmentRegistrationService.class);

    private final ShipmentRepository shipments;
    private final ManifestArchive archive;
    private final TariffClient tariffClient;
    private final ChargeCalculator calculator;
    private final ManifestMapper mapper;
    private final Clock clock;

    public ShipmentRegistrationService(ShipmentRepository shipments, ManifestArchive archive, TariffClient tariffClient,
                                       ChargeCalculator calculator, ManifestMapper mapper, Clock clock) {
        this.shipments = shipments;
        this.archive = archive;
        this.tariffClient = tariffClient;
        this.calculator = calculator;
        this.mapper = mapper;
        this.clock = clock;
    }

    /**
     * @param manifest    the parsed and validated manifest
     * @param rawManifest the request body exactly as received; this is what goes to S3
     */
    public ShipmentRecord register(DispatchManifest manifest, byte[] rawManifest) {
        // TODO: implement
        // spec 4.0 order (already validated):
        //   dupe?           -> 409
        //   archive to s3   -> evidence first
        //   try { price, total, dynamo put }
        //   catch           -> remove s3 object, 500
        //   ok              -> log + respond

        // 1. duplicate check before writing anything -> 409
        boolean duplicate;
        try {
            duplicate = shipments.manifestExists(manifest.manifestNo());
        } catch (RuntimeException e) {
            // log here so the 500 has the manifestNo
            log.error("Duplicate check failed for manifestNo={}", manifest.manifestNo(), e);
            throw e;
        }
        if (duplicate) {
            log.warn("Duplicate manifest rejected manifestNo={}", manifest.manifestNo());
            throw new DuplicateManifestException(manifest.manifestNo());
        }

        // 2. new ref, archive raw bytes (s3 first, its the evidence)
        String shipmentRef = UUID.randomUUID().toString();
        String carrierId = manifest.carrier().carrierId();
        String manifestKey = ManifestKeys.keyFor(carrierId, shipmentRef);
        try {
            archive.archive(manifestKey, rawManifest);
        } catch (RuntimeException e) {
            // nothing stored yet, nothing to undo
            log.error("Archiving manifest failed shipmentRef={} manifestNo={}", shipmentRef, manifest.manifestNo(), e);
            throw e;
        }

        // s3 object exists now, so a failure below has to remove it (spec 4.0)
        // try ends right after put() - once stored, the manifest must stay
        List<RatedParcel> rated = new ArrayList<>();
        ShipmentItem item;
        try {
            // 3. price every parcel, numbered from 1
            List<ParcelDto> parcels = manifest.parcels();
            for (int i = 0; i < parcels.size(); i++) {
                rated.add(price(i + 1, parcels.get(i), shipmentRef));
            }

            // 4. total = RATED only, count = all parcels
            BigDecimal totalCharge = rated.stream()
                    .filter(p -> p.rating() == Rating.RATED)
                    .map(RatedParcel::charge)
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .setScale(2, RoundingMode.HALF_UP); // 0.00 not 0

            item = new ShipmentItem(
                    shipmentRef,
                    manifest.manifestNo(),
                    carrierId,
                    manifest.dispatchDate(),
                    clock.instant(),
                    ShipmentState.REGISTERED,
                    rated.size(),
                    totalCharge,
                    manifestKey);

            // 5. index in dynamo
            shipments.put(item);

        } catch (RuntimeException e) {
            // 6. failed -> remove the manifest, 500
            log.error("Registration failed shipmentRef={} manifestNo={}, removing archived manifest {}",
                    shipmentRef, manifest.manifestNo(), manifestKey, e);
            try {
                archive.remove(manifestKey);
            } catch (RuntimeException cleanupFailure) {
                // cleanup failed too -> attach it, but throw the original error
                log.error("Clean-up failed, orphaned manifest left at {}", manifestKey, cleanupFailure);
                e.addSuppressed(cleanupFailure);
            }
            throw e; // -> 500 INTERNAL_ERROR
        }

        log.info("Registered shipment shipmentRef={} manifestNo={} carrierId={} parcels={} totalCharge={}",
                shipmentRef, manifest.manifestNo(), carrierId, item.parcelCount(), item.totalCharge());
        return mapper.toRecord(item, rated);
    }

    // RATED with a charge, or UNRATED. client never throws, so no try/catch
    private RatedParcel price(int parcelNo, ParcelDto parcel, String shipmentRef) {
        Optional<Tariff> tariff = tariffClient.findTariff(parcel.tariffCode());
        if (tariff.isEmpty()) {
            log.warn("Parcel UNRATED shipmentRef={} parcelNo={} tariffCode={}",
                    shipmentRef, parcelNo, parcel.tariffCode());
            return new RatedParcel(parcelNo, parcel.tariffCode(), parcel.weightKg(), null, null);
        }
        BigDecimal charge = calculator.charge(tariff.get(), parcel.weightKg());
        return new RatedParcel(parcelNo, parcel.tariffCode(), parcel.weightKg(), tariff.get(), charge);
    }
}
