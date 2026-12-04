package de.campusshop.dispatch.service;

import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.exception.ManifestValidationException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Parses and validates the raw request bytes. The controller keeps the bytes for the archive and
 * passes them here, so the archived manifest is never a re-serialised DTO.
 */
@Component
public class ManifestReader {

    private final ObjectMapper objectMapper;
    private final Validator validator;

    public ManifestReader(ObjectMapper objectMapper, Validator validator) {
        // stricter copy of the mapper, only for manifests (global would hit tariff responses too)
        //   trailing tokens -> "{...} junk" is a 400
        //   duplicate keys  -> two "manifestNo" keys is a 400
        //   no coercion     -> "weightKg": "2.5" is a 400
        this.objectMapper = objectMapper.copy()
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .configure(MapperFeature.ALLOW_COERCION_OF_SCALARS, false);
        this.validator = validator;
    }

    /**
     * @throws IOException                 when the bytes are not readable JSON for a manifest
     * @throws ManifestValidationException when a field fails validation
     */
    public DispatchManifest read(byte[] body) throws IOException {
        // blank / "null"       -> MALFORMED
        // parse                 -> wrong types = VALIDATION_FAILED
        // date must be a string -> else VALIDATION_FAILED
        // bean validation       -> VALIDATION_FAILED
        // ok                    -> manifest

        // whitespace-only came back as VALIDATION_FAILED and "null" as a 500
        // both are just unreadable -> MALFORMED (fully empty is caught by spring first)
        if (body == null || new String(body, StandardCharsets.UTF_8).isBlank()) {
            throw new JsonParseException(null, "Manifest body is empty");
        }
        DispatchManifest manifest = objectMapper.readValue(body, DispatchManifest.class);
        if (manifest == null) {
            throw new JsonParseException(null, "Manifest body is null");
        }
        // @JsonFormat misses the array form [2026,11,20], so check its a string
        JsonNode dispatchDate = objectMapper.readTree(body).get("dispatchDate");
        if (dispatchDate != null && !dispatchDate.isNull() && !dispatchDate.isTextual()) {
            throw new ManifestValidationException(List.of("dispatchDate: must be an ISO date string (YYYY-MM-DD)"));
        }
        List<String> violations = validator.validate(manifest).stream()
                .map(ManifestReader::describe)
                .sorted()
                .toList();
        if (!violations.isEmpty()) {
            throw new ManifestValidationException(violations);
        }
        return manifest;
    }

    private static String describe(ConstraintViolation<DispatchManifest> violation) {
        return violation.getPropertyPath() + ": " + violation.getMessage();
    }
}
