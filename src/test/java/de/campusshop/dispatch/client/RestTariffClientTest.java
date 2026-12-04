package de.campusshop.dispatch.client;

import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec appendix F wants the tariff client tested against a "mocked HTTP server". Done here the
 * course way (week 7 / w09 SelfCallbackSimulationTest): the app runs on a random port and serves a
 * fake tariff endpoint itself, and a {@link RestTariffClient} is pointed at this app's own address.
 * So its real HTTP (real 404s, 500s, timeouts) but the real tariff service is never called.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "tariff-service.mode=simulation")
@ActiveProfiles("inmemory")
@Import(RestTariffClientTest.FakeTariffService.class)
class RestTariffClientTest {

    @LocalServerPort
    int port;

    /** Fake tariff service, only exists in this test. */
    @RestController
    static class FakeTariffService {

        @GetMapping("/fake-tariffs/tariffs/{code}")
        ResponseEntity<Map<String, Object>> tariff(@PathVariable String code) throws InterruptedException {
            return switch (code) {
                case "TRF-1" -> ResponseEntity.ok(Map.of("tariffCode", "TRF-1", "serviceName", "Standard",
                        "baseFee", 4.50, "pricePerKg", 1.20, "fuelSurchargeRate", 0.10, "transitDays", 2));
                // 200 but the fees are missing -> cant price it
                case "NO-FEES" -> ResponseEntity.ok(Map.of("tariffCode", "NO-FEES", "serviceName", "Broken"));
                case "BOOM" -> ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
                case "UNAVAILABLE" -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
                case "SLOW" -> {
                    // a valid answer, just too late - so empty only if the timeout fired
                    Thread.sleep(1500);
                    yield ResponseEntity.ok(Map.of("tariffCode", "SLOW", "serviceName", "Standard",
                            "baseFee", 4.50, "pricePerKg", 1.20, "fuelSurchargeRate", 0.10, "transitDays", 2));
                }
                default -> ResponseEntity.notFound().build();
            };
        }
    }

    // like TariffClientConfig, pointed at ourselves, short timeout
    private RestTariffClient client(String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(500));
        factory.setReadTimeout(Duration.ofMillis(500));
        RestClient restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        return new RestTariffClient(restClient, new ManifestMapper());
    }

    private RestTariffClient selfCallingClient() {
        return client("http://localhost:" + port + "/fake-tariffs");
    }

    @Test
    void ok200IsMappedToTheInternalTariff() {
        Tariff tariff = selfCallingClient().findTariff("TRF-1").orElseThrow();
        assertThat(tariff.code()).isEqualTo("TRF-1");
        assertThat(tariff.serviceName()).isEqualTo("Standard");
        assertThat(tariff.baseFee()).isEqualByComparingTo("4.50");
        assertThat(tariff.pricePerKg()).isEqualByComparingTo("1.20");
        assertThat(tariff.fuelSurchargeRate()).isEqualByComparingTo("0.10");
    }

    @Test
    void notFound404IsEmpty() {
        assertThat(selfCallingClient().findTariff("TRF-350")).isEmpty();
    }

    @Test
    void serverError5xxIsEmptyNotAnException() {
        assertThat(selfCallingClient().findTariff("BOOM")).isEmpty();
        assertThat(selfCallingClient().findTariff("UNAVAILABLE")).isEmpty();
    }

    @Test
    void timeoutIsEmpty() {
        long start = System.nanoTime();
        Optional<Tariff> result = selfCallingClient().findTariff("SLOW");
        long tookMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(result).isEmpty();
        // gave up at the timeout, didnt wait the full 1.5s
        assertThat(tookMs).isLessThan(1200);
    }

    @Test
    void responseWithoutFeesIsEmpty() {
        assertThat(selfCallingClient().findTariff("NO-FEES")).isEmpty();
    }

    @Test
    void serviceNotRunningAtAllIsEmpty() {
        // nothing on port 1 -> refused
        Optional<Tariff> result = client("http://localhost:1").findTariff("TRF-1");
        assertThat(result).isEmpty();
    }
}
