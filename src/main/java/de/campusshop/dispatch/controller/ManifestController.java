package de.campusshop.dispatch.controller;

import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.service.ManifestReader;
import de.campusshop.dispatch.service.ShipmentRegistrationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * Accepts dispatch manifests. The body is taken as raw bytes so exactly what the partner sent can be
 * archived; parsing and validation happen on a copy of those bytes.
 */
@RestController
@Tag(name = "Manifests", description = "Carriers send dispatch manifests here")
public class ManifestController {

    // swagger example, the spec appendix C manifest
    private static final String MANIFEST_EXAMPLE = "{\n"
                            + "  \"manifestNo\": \"4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8\",\n"
                            + "  \"carrier\": { \"carrierId\": \"9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b\", \"name\": \"Campus Couriers\", \"contactEmail\": \"ops@campus-couriers.example\" },\n"
                            + "  \"dispatchDate\": \"2026-11-20\",\n"
                            + "  \"originWarehouse\": \"EDI-01\",\n"
                            + "  \"parcels\": [ { \"tariffCode\": \"TRF-1\", \"weightKg\": 2.5 }, { \"tariffCode\": \"TRF-2\", \"weightKg\": 0.8 } ],\n"
                            + "  \"carrierInternalNotes\": \"must be preserved in the archived manifest\"\n"
                            + "}";

    private final ManifestReader reader;
    private final ShipmentRegistrationService registration;

    public ManifestController(ManifestReader reader, ShipmentRegistrationService registration) {
        this.reader = reader;
        this.registration = registration;
    }

    /**
     * Register a dispatch manifest. Archives the raw manifest in S3, prices every parcel through the
     * tariff service and indexes the shipment in DynamoDB. 400 for unreadable or invalid manifests,
     * 409 for a manifestNo that was already registered.
     */
    @Operation(summary = "Register a dispatch manifest",
            description = "Validates the manifest, rejects a manifestNo that was already registered (409), archives "
                    + "the raw body unchanged in S3, prices every parcel through the tariff service (unknown "
                    + "tariff = UNRATED parcel, kept but not charged) and indexes the shipment in DynamoDB.",
            // body is byte[] (archived raw) so tell swagger what it really is
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = DispatchManifest.class),
                            examples = @ExampleObject(name = "two parcels", value = MANIFEST_EXAMPLE))))
    @ApiResponse(responseCode = "201", description = "Shipment registered")
    @ApiResponse(responseCode = "400", description = "MALFORMED_MANIFEST or VALIDATION_FAILED, nothing written")
    @ApiResponse(responseCode = "409", description = "DUPLICATE_MANIFEST, nothing written")
    @PostMapping(value = "/dispatch/manifests", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ShipmentRecord register(@RequestBody byte[] body) throws IOException {
        DispatchManifest manifest = reader.read(body);
        return registration.register(manifest, body);
    }
}
