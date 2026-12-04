package de.campusshop.dispatch.controller;

import de.campusshop.dispatch.repository.ShipmentRepository;
import de.campusshop.dispatch.support.Concurrently;
import de.campusshop.dispatch.support.StubTariffController;
import de.campusshop.dispatch.support.StubTariffSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** R9: the same manifest sent at the same moment must be accepted exactly once. */
class R9ConcurrencyTest extends StubTariffSetup {

    @Autowired
    ShipmentRepository shipments;   // the in-memory store, so we can count what was saved

    @AfterEach
    void resetStub() {
        StubTariffController.delayMillis = 0;
    }

    // a race may not show up every time, so run it 100 times: one failure is enough
    @RepeatedTest(100)
    void acceptedOnce() throws Exception {
        // fresh ids, so this test never clashes with others
        String manifestNo = "m-" + UUID.randomUUID();
        String carrierId = "car-" + UUID.randomUUID();

        // a small tariff delay is enough: with 10 parcels the gap between
        // "duplicate check" and "save" is at least 10 x 5 ms = 50 ms
        StubTariffController.delayMillis = 5;
        String body = manifest(manifestNo, carrierId, 10);

        List<Integer> statuses = Concurrently.run(5, () -> postManifest(body));
        System.out.println("R9 statuses: " + statuses);

        long accepted = statuses.stream().filter(s -> s == 201).count();
        long rejected = statuses.stream().filter(s -> s == 409).count();
        int stored = shipments.listByCarrier(carrierId).size();

        // R9: exactly one request accepted, the rest rejected as duplicates (409, not a crash), one shipment stored
        assertThat(accepted).as("requests accepted (201)").isEqualTo(1);
        assertThat(rejected).as("requests rejected as duplicates (409)").isEqualTo(4);
        assertThat(stored).as("shipments stored").isEqualTo(1);
    }
}
