package de.campusshop.dispatch.support;

import de.campusshop.dispatch.client.SimulationTariffClient;
import de.campusshop.dispatch.dto.TariffResponse;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Fake tariff service with a delay I can set, served by the app itself
 * (self-callback simulation, as in RestTariffClientTest and ILP week 7 / w09).
 * Prices are the simulation catalog, so expected charges are known.
 */
@TestComponent
@RestController
public class StubTariffController {

    /** How long every answer waits. Longer than the app's 2 s timeout = a hanging service. */
    public static volatile long delayMillis = 0;

    private final SimulationTariffClient prices = new SimulationTariffClient();

    @GetMapping("/stub-tariffs/tariffs/{code}")
    ResponseEntity<TariffResponse> tariff(@PathVariable String code) throws InterruptedException {
        Thread.sleep(delayMillis);
        return prices.findTariff(code)
                .map(t -> ResponseEntity.ok(new TariffResponse(
                        t.code(), t.serviceName(), t.baseFee(), t.pricePerKg(), t.fuelSurchargeRate(), 2)))
                .orElse(ResponseEntity.notFound().build());
    }
}
