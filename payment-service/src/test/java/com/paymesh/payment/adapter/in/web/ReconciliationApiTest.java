package com.paymesh.payment.adapter.in.web;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.paymesh.payment.ReconciliationFixture;
import com.paymesh.payment.StubLedgerReader;
import com.paymesh.payment.StubProviders;
import com.paymesh.payment.domain.reconciliation.ChargeReferences;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import({StubProviders.class, StubLedgerReader.class})
class ReconciliationApiTest extends ReconciliationFixture {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;
    private final String alpha = providerName();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private String runFor(UUID file) throws Exception {
        return mvc.perform(post("/reconciliation/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"settlementFileId\":\"%s\",\"marginSeconds\":0}".formatted(file)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void aRunReportsWhatItFoundAndTheBreaksCanBeListedAndResolved() throws Exception {
        var payment = pay(49_900, losingResponses(alpha), approving(providerName()));
        directory.use(losingResponses(alpha));
        UUID file = importFile(alpha, List.of(chargeLine(ChargeReferences.forAttempt(payment.id(), 1), 49_900)));

        String run = runFor(file);
        org.assertj.core.api.Assertions.assertThat((Integer) JsonPath.read(run, "$.opened")).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThat((Boolean) JsonPath.read(run, "$.ledgerChecked")).isTrue();

        String listed = mvc.perform(get("/reconciliation/breaks").param("status", "OPEN").param("provider", alpha))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].type").value("UNCONFIRMED"))
                .andExpect(jsonPath("$[0].subject").value("CHARGE"))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(listed, "$[0].id");

        mvc.perform(post("/reconciliation/breaks/{id}/resolve", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"REVERSE_CHARGE\",\"resolvedBy\":\"alice\",\"note\":\"customer charged, payment failed over\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.resolution").value("REVERSED"));
        mvc.perform(get("/reconciliation/breaks/{id}", id)).andExpect(jsonPath("$.resolvedBy").value("alice"));
        mvc.perform(post("/reconciliation/breaks/{id}/resolve", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"ACKNOWLEDGE\",\"resolvedBy\":\"bob\",\"note\":\"again\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void anActionThatDoesNotApplyIsUnprocessableAndAMissingNoteToo() throws Exception {
        pay(10_000, approving(alpha));
        UUID file = importFile(alpha, List.of(chargeLine("ghost-1", 777)));
        runFor(file);
        String id = JsonPath.read(mvc.perform(get("/reconciliation/breaks").param("provider", alpha).param("type", "UNKNOWN"))
                .andReturn().getResponse().getContentAsString(), "$[0].id");

        mvc.perform(post("/reconciliation/breaks/{id}/resolve", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"REVERSE_CHARGE\",\"resolvedBy\":\"alice\",\"note\":\"x\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(containsString("UNCONFIRMED")));
        mvc.perform(post("/reconciliation/breaks/{id}/resolve", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"ACKNOWLEDGE\",\"resolvedBy\":\"alice\"}"))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(post("/reconciliation/breaks/{id}/resolve", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"DELETE_EVERYTHING\",\"resolvedBy\":\"alice\",\"note\":\"x\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownThingsAreNotFoundAndABadRequestIsRejected() throws Exception {
        mvc.perform(post("/reconciliation/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"settlementFileId\":\"%s\"}".formatted(UUID.randomUUID())))
                .andExpect(status().isNotFound());
        mvc.perform(get("/reconciliation/breaks/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(get("/reconciliation/runs/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(post("/reconciliation/runs").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/reconciliation/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"settlementFileId\":\"%s\",\"marginSeconds\":99999}".formatted(UUID.randomUUID())))
                .andExpect(status().isBadRequest());
    }

    @Test
    void runsCanBeListedAndLookedUp() throws Exception {
        pay(10_000, approving(alpha));
        String run = runFor(importFile(alpha, List.of()));
        String id = JsonPath.read(run, "$.id");

        mvc.perform(get("/reconciliation/runs").param("provider", alpha)).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(id));
        mvc.perform(get("/reconciliation/runs/{id}", id)).andExpect(status().isOk()).andExpect(jsonPath("$.provider").value(alpha));
    }
}