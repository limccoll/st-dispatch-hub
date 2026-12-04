package de.campusshop.dispatch.controller;

import de.campusshop.dispatch.support.StubTariffController;
import de.campusshop.dispatch.support.StubTariffSetup;
import de.campusshop.dispatch.support.TimingStats;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** R7: how long a 10-parcel POST takes with a healthy and with a slow tariff service. */
class R7TimingTest extends StubTariffSetup {

    static final int PARCELS = 10;
    static final int WARM_UP = 10;   // first runs are slow while the JVM warms up, so not counted
    static final int RUNS = 100;

    @AfterEach
    void resetStub() {
        StubTariffController.delayMillis = 0;
    }

    @Test
    void healthyTariff() {
        TimingStats stats = measure(0);
        System.out.println("R7 healthy tariff (0 ms): " + stats.summary());

        // my target (the spec sets none): p95 within 50 ms, about 7x the 7 ms baseline
        assertThat(stats.p95()).isLessThanOrEqualTo(50);
    }

    @Test
    void slowTariff() {
        TimingStats stats = measure(50);
        System.out.println("R7 slow tariff (50 ms per call): " + stats.summary());

        // parcels are priced one after another, so a POST can't beat 10 x 50 ms
        assertThat(stats.median()).isGreaterThanOrEqualTo(PARCELS * 50);
    }

    /** Sends WARM_UP + RUNS new manifests with the given tariff delay and times the last RUNS. */
    private TimingStats measure(long tariffDelayMillis) {
        StubTariffController.delayMillis = tariffDelayMillis;
        for (int i = 0; i < WARM_UP; i++) {
            postManifest(newManifest());
        }

        TimingStats stats = new TimingStats();
        for (int i = 0; i < RUNS; i++) {
            String body = newManifest();
            // check 201, so a fast error can't pass as a fast response
            stats.time(() -> assertThat(postManifest(body)).isEqualTo(201));
        }
        return stats;
    }

    private static String newManifest() {
        return manifest("m-" + UUID.randomUUID(), "car-r7", PARCELS);
    }
}
