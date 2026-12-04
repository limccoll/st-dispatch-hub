package de.campusshop.dispatch.service;

import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.exception.ShipmentNotFoundException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Read and delete operations on registered shipments. Unknown shipments end in
 * {@code ShipmentNotFoundException} (404).
 *
 * <p>TODO (student): implement the four methods and document your deletion policy here — see
 * CW2 spec §2.1.
 *
 * <p><b>Deletion policy:</b> {@code DELETE /shipments/{shipmentRef}} removes <b>both</b> the
 * DynamoDB item and the archived manifest in S3 and answers {@code 204 No Content}. The item is
 * deleted first so the shipment disappears from every read endpoint straight away; then the S3
 * object goes. If the S3 delete were to fail the result is a stray manifest with no shipment
 * pointing at it (and a 500), which is safer than a shipment whose manifestKey points at nothing.
 */
@Service
public class ShipmentQueryService {

    private static final Logger log = LoggerFactory.getLogger(ShipmentQueryService.class);

    private final ShipmentRepository shipments;
    private final ManifestArchive archive;
    private final ManifestMapper mapper;

    public ShipmentQueryService(ShipmentRepository shipments, ManifestArchive archive, ManifestMapper mapper) {
        this.shipments = shipments;
        this.archive = archive;
        this.mapper = mapper;
    }

    public ShipmentSummary find(String shipmentRef) {
        // TODO: implement
        return mapper.toSummary(load(shipmentRef));
    }

    /** Oldest dispatchDate first. */
    public List<ShipmentSummary> listByCarrier(String carrierId) {
        // TODO: implement
        // already oldest first. unknown carrier -> empty list, not 404
        return shipments.listByCarrier(carrierId).stream()
                .map(mapper::toSummary)
                .toList();
    }

    /** The archived manifest bytes. */
    public byte[] manifest(String shipmentRef) {
        // TODO: implement
        // dynamo for the key (and the 404), then s3 for the raw bytes
        ShipmentItem item = load(shipmentRef);
        return archive.fetch(item.manifestKey())
                .orElseThrow(() -> {
                    // item but no s3 object - shouldnt happen, still a 404
                    log.warn("No archived manifest for shipmentRef={} manifestKey={}", shipmentRef, item.manifestKey());
                    return new ShipmentNotFoundException(shipmentRef);
                });
    }

    public void delete(String shipmentRef) {
        // TODO: implement
        // policy: delete both, 204
        //   load item   -> 404 if unknown, gives the manifestKey
        //   delete item -> gone from reads straight away
        //   delete s3   -> if this fails: stray manifest, but no broken shipment
        ShipmentItem item = load(shipmentRef);

        shipments.remove(shipmentRef);
        archive.remove(item.manifestKey());
        log.info("Deleted shipment shipmentRef={} manifestNo={} manifestKey={}",
                shipmentRef, item.manifestNo(), item.manifestKey());
    }

    // unknown ref -> 404
    private ShipmentItem load(String shipmentRef) {
        return shipments.get(shipmentRef)
                .orElseThrow(() -> new ShipmentNotFoundException(shipmentRef));
    }
}
