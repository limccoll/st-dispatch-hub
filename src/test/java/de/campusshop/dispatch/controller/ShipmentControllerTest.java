package de.campusshop.dispatch.controller;

import de.campusshop.dispatch.config.ClockConfig;
import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.exception.ShipmentNotFoundException;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.service.ShipmentQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Controller slice only (week 6: smallest slice that proves the point) - the service is a
 * {@code @MockitoBean}, so this checks the http side: paths, status codes, json shape, ProblemReport.
 */
@WebMvcTest(ShipmentController.class)
@Import(ClockConfig.class) // ProblemReportAdvice needs the clock
class ShipmentControllerTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ShipmentQueryService queries;

    private static final String REF = "1f2e3d4c-5b6a-4789-8abc-def012345678";

    private static final ShipmentSummary SUMMARY = new ShipmentSummary(REF, "man-1", "car-1",
            LocalDate.parse("2026-11-20"), Instant.parse("2026-11-20T09:15:00Z"), ShipmentState.REGISTERED, 2,
            new BigDecimal("16.99"), "manifests/car-1/" + REF + ".json");

    @Test
    void getShipmentReturnsTheSummaryJson() throws Exception {
        when(queries.find(REF)).thenReturn(SUMMARY);
        mvc.perform(get("/shipments/{ref}", REF))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipmentRef").value(REF))
                .andExpect(jsonPath("$.dispatchDate").value("2026-11-20"))        // ISO date, not an array
                .andExpect(jsonPath("$.registeredAt").value("2026-11-20T09:15:00Z")) // ISO instant
                .andExpect(jsonPath("$.totalCharge").value(16.99))
                .andExpect(jsonPath("$.state").value("REGISTERED"));
    }

    @Test
    void unknownShipmentIsA404ProblemReport() throws Exception {
        when(queries.find(REF)).thenThrow(new ShipmentNotFoundException(REF));
        mvc.perform(get("/shipments/{ref}", REF))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("No shipment exists for shipmentRef " + REF))
                .andExpect(jsonPath("$.path").value("/shipments/" + REF))
                .andExpect(jsonPath("$.occurredAt").exists());
    }

    @Test
    void manifestIsReturnedAsTheRawBytes() throws Exception {
        String raw = "{ \"manifestNo\": \"m\",  \"carrierInternalNotes\": \"keep\" }";
        when(queries.manifest(REF)).thenReturn(raw.getBytes(StandardCharsets.UTF_8));
        mvc.perform(get("/shipments/{ref}/manifest", REF))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/json"))
                .andExpect(content().string(raw));
    }

    @Test
    void carrierListIsAJsonArray() throws Exception {
        when(queries.listByCarrier("car-1")).thenReturn(List.of(SUMMARY));
        mvc.perform(get("/carriers/{id}/shipments", "car-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].shipmentRef").value(REF));
    }

    @Test
    void deleteIs204AndUnknownDeleteIs404() throws Exception {
        mvc.perform(delete("/shipments/{ref}", REF)).andExpect(status().isNoContent());
        verify(queries).delete(REF);

        doThrow(new ShipmentNotFoundException("nope")).when(queries).delete("nope");
        mvc.perform(delete("/shipments/{ref}", "nope"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"));
    }

    @Test
    void unexpectedFailureIsA500InternalError() throws Exception {
        when(queries.find(REF)).thenThrow(new IllegalStateException("boom"));
        mvc.perform(get("/shipments/{ref}", REF))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value("Unexpected server error")); // no internals leaked
    }
}
