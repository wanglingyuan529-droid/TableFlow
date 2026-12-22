package com.tableflow.web;

import com.tableflow.service.RestaurantService;
import com.tableflow.service.WaitEstimator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({StaffController.class, CustomerController.class})
class TableFlowWebTest {

    private static final String REQUEST_ID = "32fc76fa-2846-4054-b86f-26167e35c4c3";
    private static final String TICKET_ID = "fa080f9d-c03f-474a-ae59-19a800a4ad88";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private RestaurantService restaurant;
    @MockitoBean
    private WaitEstimator waitEstimator;

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "::1"})
    void staffBoardAcceptsLoopback(String address) throws Exception {
        mvc.perform(get("/api/staff/board").with(request -> {
            request.setRemoteAddr(address);
            return request;
        })).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));

        verify(restaurant).board();
    }

    @Test
    void staffBoardRejectsLanClientDespiteForwardingHeaders() throws Exception {
        mvc.perform(get("/api/staff/board")
                .with(request -> {
                    request.setRemoteAddr("192.168.1.42");
                    return request;
                })
                .header("Forwarded", "for=127.0.0.1")
                .header("X-Forwarded-For", "127.0.0.1"))
                .andExpect(status().isForbidden())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.code").value("STAFF_LOCAL_ONLY"));

        verifyNoInteractions(restaurant);
    }

    @Test
    void guestCanTakeTicketAndViewScreenOverLan() throws Exception {
        mvc.perform(post("/api/tickets")
                .with(request -> {
                    request.setRemoteAddr("192.168.1.42");
                    return request;
                })
                .header("Idempotency-Key", REQUEST_ID)
                .contentType(APPLICATION_JSON)
                .content("{\"partySize\":5}"))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));

        mvc.perform(get("/api/screen")
                .with(request -> {
                    request.setRemoteAddr("192.168.1.42");
                    return request;
                }))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));

        verify(restaurant).issue(eq(REQUEST_ID), argThat(ticket -> ticket.partySize() == 5));
        verify(restaurant).screen();
    }

    @Test
    void numberAndQueryTokenCannotAuthorizeTicketAccess() throws Exception {
        mvc.perform(get("/api/tickets/{id}", TICKET_ID).queryParam("accessToken", "sample-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_NOT_FOUND"));

        mvc.perform(patch("/api/tickets/{id}", TICKET_ID)
                .header("Idempotency-Key", REQUEST_ID)
                .header(HttpHeaders.AUTHORIZATION, "Basic sample-token")
                .contentType(APPLICATION_JSON)
                .content("{\"partySize\":4}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_NOT_FOUND"));

        mvc.perform(post("/api/tickets/{id}/cancel", TICKET_ID)
                .header("Idempotency-Key", REQUEST_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TICKET_NOT_FOUND"));

        verifyNoInteractions(restaurant);
    }

    @Test
    void bearerTokenReachesTicketService() throws Exception {
        mvc.perform(get("/api/tickets/{id}", TICKET_ID)
                .header(HttpHeaders.AUTHORIZATION, "bEaReR sample-token"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));

        verify(restaurant).customerTicket(TICKET_ID, "sample-token");
    }

    @Test
    void changingPartySizeCanOmitCategoryConfirmation() throws Exception {
        mvc.perform(patch("/api/tickets/{id}", TICKET_ID)
                .header("Idempotency-Key", REQUEST_ID)
                .header(HttpHeaders.AUTHORIZATION, "Bearer sample-token")
                .contentType(APPLICATION_JSON)
                .content("{\"partySize\":4}"))
                .andExpect(status().isOk());

        verify(restaurant).changeTicket(eq(TICKET_ID), eq("sample-token"), eq(REQUEST_ID),
                argThat(input -> input.partySize() == 4 && !Boolean.TRUE.equals(input.confirmCategoryChange())));
    }

    @ParameterizedTest
    @ValueSource(strings = {"5.5", "5.0", "\"5\"", "true"})
    void partySizeRejectsNonIntegerJson(String input) throws Exception {
        mvc.perform(post("/api/tickets")
                .header("Idempotency-Key", REQUEST_ID)
                .contentType(APPLICATION_JSON)
                .content("{\"partySize\":" + input + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARTY_SIZE"));

        verifyNoInteractions(restaurant);
    }

    @Test
    void tableFeaturesRejectEnumOrdinals() throws Exception {
        mvc.perform(post("/api/tickets")
                .header("Idempotency-Key", REQUEST_ID)
                .contentType(APPLICATION_JSON)
                .content("{\"partySize\":5,\"required\":[0]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_JSON"));

        verifyNoInteractions(restaurant);
    }

    @Test
    void takingTicketRequiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/tickets")
                .contentType(APPLICATION_JSON)
                .content("{\"partySize\":5}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.header").value("Idempotency-Key"));

        verifyNoInteractions(restaurant);
    }
}
