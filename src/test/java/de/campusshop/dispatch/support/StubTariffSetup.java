package de.campusshop.dispatch.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;

/**
 * Starts the whole app on port 18080 with the in-memory stores, calling the stub tariff
 * service over real HTTP. R7 and R9 tests extend this, so they share one running app.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
        "server.port=18080",
        "tariff-service.mode=rest",
        "tariff-service.url=http://localhost:18080/stub-tariffs"})
@ActiveProfiles("inmemory")
@Import(StubTariffController.class)
public abstract class StubTariffSetup {

    protected static final String APP_URL = "http://localhost:18080";

    private final RestClient http = RestClient.create(APP_URL);

    /** POSTs a manifest over real HTTP and returns the status code (201, 409, ...). */
    protected int postManifest(String body) {
        return http.post().uri("/dispatch/manifests")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange((request, response) -> response.getStatusCode().value());
    }

    /** A valid manifest with the given number and carrier, and {@code parcels} TRF-1 parcels of 2.5 kg. */
    protected static String manifest(String manifestNo, String carrierId, int parcels) {
        String parcel = "{\"tariffCode\":\"TRF-1\",\"weightKg\":2.5}";
        String parcelList = "[" + String.join(",", java.util.Collections.nCopies(parcels, parcel)) + "]";
        return """
                {"manifestNo":"%s",
                 "carrier":{"carrierId":"%s","name":"Campus Couriers","contactEmail":"ops@campus-couriers.example"},
                 "dispatchDate":"2026-11-20","originWarehouse":"EDI-01",
                 "parcels":%s}""".formatted(manifestNo, carrierId, parcelList);
    }
}
