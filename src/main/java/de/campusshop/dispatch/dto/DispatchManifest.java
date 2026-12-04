package de.campusshop.dispatch.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.util.List;

/**
 * Inbound body of {@code POST /dispatch/manifests}. Fields the service does not know are ignored
 * here; they survive only in the archived raw manifest.
 */
public record DispatchManifest(
        @NotBlank String manifestNo,
        @NotNull @Valid CarrierDto carrier,
        // strict YYYY-MM-DD only (spec 2.2). without it 20261120 became year 57443!
        // uuuu not yyyy - strict mode needs it. [2026,11,20] still gets past, ManifestReader checks that
        @NotNull @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "uuuu-MM-dd", lenient = OptBoolean.FALSE)
        LocalDate dispatchDate,
        String originWarehouse,
        @NotEmpty List<@NotNull @Valid ParcelDto> parcels) {
}
