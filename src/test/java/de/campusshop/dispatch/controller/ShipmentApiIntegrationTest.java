package de.campusshop.dispatch.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Drives the whole API in-process with the {@code inmemory} profile (in-memory S3 and DynamoDB
 * replacements) and simulated tariffs, so no Docker is needed.
 */
@SpringBootTest(properties = "tariff-service.mode=simulation")
@ActiveProfiles("inmemory")
@AutoConfigureMockMvc
class ShipmentApiIntegrationTest {

    @Autowired
    private MockMvc mvc;

    // the in-memory stores, so tests can look inside them (week 10)
    // spy on the archive to check nothing reached s3
    @MockitoSpyBean
    private ManifestArchive archive;
    @Autowired
    private ShipmentRepository shipments;

    @Autowired
    private ObjectMapper json;

    // stores are shared between tests, so each test uses its own ids
    private static String manifest(String manifestNo, String carrierId, String parcels) {
        return """
                {"manifestNo":"%s",
                 "carrier":{"carrierId":"%s","name":"Campus Couriers","contactEmail":"ops@campus-couriers.example"},
                 "dispatchDate":"2026-11-20","originWarehouse":"EDI-01",
                 "parcels":%s,
                 "carrierInternalNotes":"must be preserved in the archived manifest"}""".formatted(manifestNo, carrierId, parcels);
    }

    private static final String TWO_PARCELS =
            "[{\"tariffCode\":\"TRF-1\",\"weightKg\":2.5},{\"tariffCode\":\"TRF-2\",\"weightKg\":0.8}]";

    private static String newId() {
        return UUID.randomUUID().toString();
    }

    private ResultActions post(String body) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post("/dispatch/manifests")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private List<ShipmentItem> storedFor(String carrierId) {
        return shipments.listByCarrier(carrierId);
    }

    @Test
    void healthIsUp() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP")); // the marker waits for exactly this
    }

    @Test
    void registerReadListAndDelete() throws Exception {
        // TODO: POST /dispatch/manifests (201), then GET /shipments/{ref}, GET /shipments/{ref}/manifest,
        //       GET /carriers/{carrierId}/shipments and DELETE /shipments/{ref}; finally expect 404
        String carrierId = newId();
        String body = manifest(newId(), carrierId, TWO_PARCELS);

        // register (simulated tariffs match the reference service)
        String response = post(body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("REGISTERED"))
                .andExpect(jsonPath("$.parcelCount").value(2))
                .andExpect(jsonPath("$.totalCharge").value(16.99))
                .andExpect(jsonPath("$.parcels[0].charge").value(8.25))
                .andExpect(jsonPath("$.parcels[1].charge").value(8.74))
                .andExpect(jsonPath("$.parcels[*].rating", everyItem(is("RATED"))))
                .andReturn().getResponse().getContentAsString();
        String ref = json.readTree(response).get("shipmentRef").asText();
        String key = "manifests/" + carrierId + "/" + ref + ".json";

        // stores: raw body archived, item points at it
        assertThat(archive.fetch(key)).hasValueSatisfying(raw ->
                assertThat(new String(raw, StandardCharsets.UTF_8)).isEqualTo(body)); // incl carrierInternalNotes
        ShipmentItem item = shipments.get(ref).orElseThrow();
        assertThat(item.manifestKey()).isEqualTo(key);
        assertThat(item.totalCharge()).isEqualByComparingTo("16.99");
        assertThat(item.parcelCount()).isEqualTo(2);

        mvc.perform(get("/shipments/{ref}", ref))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipmentRef").value(ref))
                .andExpect(jsonPath("$.manifestKey").value(key))
                .andExpect(jsonPath("$.parcels").doesNotExist());
        mvc.perform(get("/shipments/{ref}/manifest", ref))
                .andExpect(status().isOk())
                .andExpect(content().string(body));
        mvc.perform(get("/carriers/{carrierId}/shipments", carrierId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].shipmentRef", hasItem(ref)));

        // delete: item + manifest gone, 204
        mvc.perform(delete("/shipments/{ref}", ref)).andExpect(status().isNoContent());
        assertThat(shipments.get(ref)).isEmpty();
        assertThat(archive.fetch(key)).isEmpty();
        mvc.perform(get("/shipments/{ref}", ref))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"))
                .andExpect(jsonPath("$.path").value("/shipments/" + ref));
    }

    @Test
    void unknownTariffCodeIsKeptAsUnrated() throws Exception {
        String carrierId = newId();
        post(manifest(newId(), carrierId,
                "[{\"tariffCode\":\"TRF-1\",\"weightKg\":2.5},{\"tariffCode\":\"TRF-9999\",\"weightKg\":1.0}]"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.parcelCount").value(2))
                .andExpect(jsonPath("$.totalCharge").value(8.25))
                .andExpect(jsonPath("$.parcels[1].rating").value("UNRATED"))
                .andExpect(jsonPath("$.parcels[1].charge").value(nullValue()))
                .andExpect(jsonPath("$.parcels[1].serviceName").value(nullValue()))
                .andExpect(jsonPath("$.parcels[1].tariffCode").value("TRF-9999"));
        assertThat(storedFor(carrierId)).hasSize(1);
    }

    // ---- R1 at system level (ST portfolio) ----

    @Test
    void allUnratedTotalIsZero() throws Exception {
        // no RATED parcels -> total 0.00, stored with two decimals
        String carrierId = newId();
        post(manifest(newId(), carrierId,
                "[{\"tariffCode\":\"TRF-9998\",\"weightKg\":1.0},{\"tariffCode\":\"TRF-9999\",\"weightKg\":2.0}]"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalCharge").value(0.0));
        assertThat(storedFor(carrierId).get(0).totalCharge().toPlainString()).isEqualTo("0.00");
    }

    @Test
    void smallestWeightIsPricedEndToEnd() throws Exception {
        // a tiny weight just above the 0 boundary is accepted and priced: (4.50 + 1.20 * 0.004) * 1.10 = 4.95528 -> 4.96
        // (4.95 would mean the weight was ignored or the subtotal was rounded early)
        post(manifest(newId(), newId(), "[{\"tariffCode\":\"TRF-1\",\"weightKg\":0.004}]"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalCharge").value(4.96));
    }

    @Test
    void carrierListIsOldestDispatchDateFirst() throws Exception {
        String carrierId = newId();
        post(manifest(newId(), carrierId, TWO_PARCELS).replace("2026-11-20", "2026-12-01")).andExpect(status().isCreated());
        post(manifest(newId(), carrierId, TWO_PARCELS).replace("2026-11-20", "2026-10-01")).andExpect(status().isCreated());

        mvc.perform(get("/carriers/{carrierId}/shipments", carrierId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].dispatchDate").value("2026-10-01"))
                .andExpect(jsonPath("$[1].dispatchDate").value("2026-12-01"));
    }

    @Test
    void unknownReferencesAre404ProblemReports() throws Exception {
        String unknown = "00000000-0000-4000-8000-000000000000";
        mvc.perform(get("/shipments/{ref}", unknown)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"));
        mvc.perform(get("/shipments/{ref}/manifest", unknown)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"));
        mvc.perform(delete("/shipments/{ref}", unknown)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"));
    }

    @Test
    void invalidManifestsAreRejected() throws Exception {
        // TODO: missing carrier.carrierId, invalid contactEmail, empty parcels, weightKg <= 0 -> 400
        String carrierId = newId();
        String valid = manifest(newId(), carrierId, TWO_PARCELS);
        List<String> invalid = List.of(
                valid.replace("\"carrierId\":\"" + carrierId + "\",", ""),           // missing carrierId
                valid.replace("ops@campus-couriers.example", "not-an-email"),       // invalid email
                manifest(newId(), carrierId, "[]"),                                  // empty parcels
                manifest(newId(), carrierId, "[{\"tariffCode\":\"TRF-1\",\"weightKg\":0}]"),   // weight 0
                manifest(newId(), carrierId, "[{\"tariffCode\":\"TRF-1\",\"weightKg\":-1}]"),  // negative
                valid.replace("\"2026-11-20\"", "20261120"),                        // date as a number
                valid.replace("\"2026-11-20\"", "[2026,11,20]"),                    // date as an array
                valid.replace("\"2026-11-20\"", "\"2026-11-20T10:00:00\""),         // date with a time
                valid.replace("\"2026-11-20\"", "\"2026-02-30\""),                  // no such day
                manifest(newId(), carrierId, "[{\"tariffCode\":\"TRF-1\",\"weightKg\":\"2.5\"}]")); // weight as text
        for (String body : invalid) {
            post(body).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));
        }
        // nothing written, dynamo or s3
        assertThat(storedFor(carrierId)).isEmpty();
        verify(archive, never()).archive(any(), any());
    }

    @Test
    void wrongTypeErrorsNameTheJsonFieldNotJavaClasses() throws Exception {
        post(manifest(newId(), newId(), "[{\"tariffCode\":\"TRF-1\",\"weightKg\":\"heavy\"}]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.violations[0]").value("parcels[0].weightKg: wrong type"));
    }

    @Test
    void unreadableBodiesAreMalformed() throws Exception {
        String valid = manifest(newId(), newId(), TWO_PARCELS);
        List<String> unreadable = List.of(
                "{ \"manifestNo\": \"x\", \"parcels\": [ ",                 // truncated (spec N1)
                "", "   ", "null",                                          // nothing in it
                valid + " trailing junk",                                   // junk after the object
                valid + " {}",                                              // a second json value
                "[]",                                                       // not even an object
                valid.replaceFirst("\"manifestNo\"", "\"manifestNo\":\"dupe\",\"manifestNo\"")); // key twice
        for (String body : unreadable) {
            post(body).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("MALFORMED_MANIFEST"));
        }
        verify(archive, never()).archive(any(), any());
    }

    @Test
    void duplicateManifestIsAConflict() throws Exception {
        // TODO: register the same manifestNo twice -> 409 DUPLICATE_MANIFEST
        String carrierId = newId();
        String manifestNo = newId();
        post(manifest(manifestNo, carrierId, TWO_PARCELS)).andExpect(status().isCreated());

        post(manifest(manifestNo, carrierId, TWO_PARCELS))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_MANIFEST"));

        assertThat(storedFor(carrierId)).hasSize(1); // the second one wrote nothing...
        verify(archive, times(1)).archive(any(), any()); // ...not even to s3
    }
}
