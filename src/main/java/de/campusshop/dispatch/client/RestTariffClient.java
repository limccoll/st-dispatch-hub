package de.campusshop.dispatch.client;

import de.campusshop.dispatch.dto.TariffResponse;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Tariff;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Optional;

/**
 * Calls the external tariff service ({@code GET {url}/tariffs/{tariffCode}}).
 *
 * <p>Base URL and timeouts are already set on the injected {@link RestClient} in
 * {@link de.campusshop.dispatch.config.TariffClientConfig}.
 *
 * <p>TODO (student): implement {@link #findTariff(String)} — see CW2 spec §3.
 */
@Component
// real client for anything except "simulation" (template had havingValue = "rest").
// the tariff service uses the same env var with default/marking - if that reached us,
// no client matched and the app didnt start. SimulationTariffClient has the opposite check
@ConditionalOnExpression("'${tariff-service.mode:rest}' != 'simulation'")
public class RestTariffClient implements TariffClient {

    private static final Logger log = LoggerFactory.getLogger(RestTariffClient.class);

    private final RestClient restClient;
    private final ManifestMapper mapper;

    public RestTariffClient(RestClient tariffRestClient, ManifestMapper mapper) {
        this.restClient = tariffRestClient;
        this.mapper = mapper;
    }

    /**
     * Calls the tariff service and maps the JSON to the internal model. A {@code 404}, a timeout or
     * any other failure must end as an empty result, never as an exception.
     */
    @Override
    public Optional<Tariff> findTariff(String tariffCode) {
        // TODO: implement
        // GET /tariffs/{code}
        //   200 + all fees  -> Tariff
        //   missing a fee   -> empty
        //   404             -> empty (normal, unknown code)
        //   timeout/5xx     -> empty + warn
        // never throws, so a tariff problem cant break a registration
        try {
            // uri template so the code gets url-encoded
            TariffResponse response = restClient.get()
                    .uri("/tariffs/{tariffCode}", tariffCode)
                    .retrieve()
                    .body(TariffResponse.class);

            // no body or a fee missing -> cant price it -> UNRATED
            // (otherwise the calculator NPEs and the whole POST is a 500)
            if (response == null || response.baseFee() == null || response.pricePerKg() == null
                    || response.fuelSurchargeRate() == null) {
                log.debug("Tariff response for tariffCode={} is empty or incomplete", tariffCode);
                return Optional.empty();
            }

            // external dto never leaves the client
            return Optional.of(mapper.toTariff(response));

        } catch (HttpClientErrorException.NotFound e) {
            // unknown code is normal, not an error -> UNRATED
            // debug only, the service logs the UNRATED parcel anyway
            log.debug("No tariff for tariffCode={} (404)", tariffCode);
            return Optional.empty();
        } catch (RestClientException e) {
            // timeout, 5xx, refused, bad json -> all RestClientException
            // still UNRATED, but warn - the service being down is worth noticing
            log.warn("Tariff lookup failed for tariffCode={}: {}", tariffCode, e.getMessage());
            return Optional.empty();
        }
    }
}
