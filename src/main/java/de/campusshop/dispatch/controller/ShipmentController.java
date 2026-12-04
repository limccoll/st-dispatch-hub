package de.campusshop.dispatch.controller;

import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.service.ShipmentQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Read and delete endpoints for registered shipments.
 */
@RestController
@Tag(name = "Shipments", description = "Operators look up, list and delete registered shipments")
public class ShipmentController {

    private final ShipmentQueryService queries;

    public ShipmentController(ShipmentQueryService queries) {
        this.queries = queries;
    }

    /** One shipment. The indexed shipment; 404 when unknown. */
    @Operation(summary = "Get one shipment", description = "The indexed shipment from DynamoDB (no parcels).")
    @ApiResponse(responseCode = "200", description = "Found")
    @ApiResponse(responseCode = "404", description = "SHIPMENT_NOT_FOUND")
    @GetMapping("/shipments/{shipmentRef}")
    public ShipmentSummary shipment(
            @Parameter(description = "Shipment reference (UUID generated at registration)", example = "1f2e3d4c-5b6a-4789-8abc-def012345678")
            @PathVariable String shipmentRef) {
        return queries.find(shipmentRef);
    }

    /** Archived manifest. The manifest exactly as the partner sent it. */
    @GetMapping(value = "/shipments/{shipmentRef}/manifest", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Get the archived manifest",
            description = "The manifest exactly as the carrier sent it, byte for byte from S3 (unknown fields included).")
    @ApiResponse(responseCode = "200", description = "The raw manifest")
    @ApiResponse(responseCode = "404", description = "SHIPMENT_NOT_FOUND")
    public byte[] manifest(@Parameter(description = "Shipment reference (UUID generated at registration)") @PathVariable String shipmentRef) {
        return queries.manifest(shipmentRef);
    }

    /** Shipments of a carrier. Oldest dispatchDate first. */
    @GetMapping("/carriers/{carrierId}/shipments")
    @Operation(summary = "List a carrier's shipments", description = "Oldest dispatchDate first. Unknown carrier = empty list.")
    public List<ShipmentSummary> carrierShipments(
            @Parameter(description = "Carrier id (UUID)", example = "9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b")
            @PathVariable String carrierId) {
        return queries.listByCarrier(carrierId);
    }

    /** Delete a shipment. Removes the shipment; the archived manifest per the documented policy. */
    @DeleteMapping("/shipments/{shipmentRef}")
    @ResponseStatus(HttpStatus.NO_CONTENT) // use HttpStatus.ACCEPTED (202) if your policy keeps the archived manifest
    @Operation(summary = "Delete a shipment",
            description = "Deletion policy: removes BOTH the DynamoDB item and the archived manifest in S3, "
                    + "then answers 204. The archived manifest is not retained.")
    @ApiResponse(responseCode = "204", description = "Shipment and archived manifest deleted")
    @ApiResponse(responseCode = "404", description = "SHIPMENT_NOT_FOUND")
    public void delete(@Parameter(description = "Shipment reference (UUID generated at registration)") @PathVariable String shipmentRef) {
        queries.delete(shipmentRef);
    }
}
