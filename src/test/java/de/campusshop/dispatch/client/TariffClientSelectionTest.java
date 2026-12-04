package de.campusshop.dispatch.client;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which tariff client does spring actually wire for a given tariff-service.mode? Exactly one of
 * RestTariffClient / SimulationTariffClient must exist for every value, otherwise the app doesnt
 * start (no bean, or two beans). Also the only place the real TariffClientConfig wiring is loaded.
 */
class TariffClientSelectionTest {

    // marking/default are the tariff service's values - should still give the real client
    @Nested
    @SpringBootTest(properties = {"tariff-service.mode=marking", "tariff-service.url=http://localhost:1"})
    @ActiveProfiles("inmemory")
    class MarkingMeansRest {
        @Autowired
        TariffClient client;

        @Test
        void realClient() {
            assertThat(client).isInstanceOf(RestTariffClient.class);
        }
    }

    @Nested
    @SpringBootTest(properties = "tariff-service.url=http://localhost:1") // mode not set at all
    @ActiveProfiles("inmemory")
    class MissingMeansRest {
        @Autowired
        TariffClient client;

        @Test
        void realClient() {
            assertThat(client).isInstanceOf(RestTariffClient.class);
        }
    }

    @Nested
    @SpringBootTest(properties = "tariff-service.mode=simulation")
    @ActiveProfiles("inmemory")
    class SimulationMeansSimulation {
        @Autowired
        TariffClient client;

        @Test
        void simulatedClient() {
            assertThat(client).isInstanceOf(SimulationTariffClient.class);
        }
    }

    // used to create both clients and fail startup
    @Nested
    @SpringBootTest(properties = {"tariff-service.mode=Simulation", "tariff-service.url=http://localhost:1"})
    @ActiveProfiles("inmemory")
    class MixedCaseStillStartsWithOneClient {
        @Autowired
        TariffClient client;

        @Test
        void exactlyOneClient() {
            assertThat(client).isInstanceOf(RestTariffClient.class);
        }
    }
}
