package com.paymesh.payment.adapter.in.web;

import static com.paymesh.payment.SettlementFiles.FROM;
import static com.paymesh.payment.SettlementFiles.TO;
import static com.paymesh.payment.SettlementFiles.charge;
import static com.paymesh.payment.SettlementFiles.file;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.ScriptedSettlementSource;
import com.paymesh.payment.StubSettlementSource;
import com.paymesh.payment.domain.reconciliation.SettlementSourceException;
import java.time.Instant;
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

@Import(StubSettlementSource.class)
class SettlementApiTest extends PostgresTestSupport {

    private static final MediaType CSV = MediaType.parseMediaType("text/csv");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ScriptedSettlementSource source;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private static String uniqueFile(String provider) {
        String id = UUID.randomUUID().toString();
        return file(provider, List.of(charge(id + ":1", "sim_" + id, 49_900, Instant.parse("2026-12-31T09:58:12.123Z"))));
    }

    private static String fetchBody(String provider) {
        return "{\"provider\":\"%s\",\"from\":\"%s\",\"to\":\"%s\"}".formatted(provider, FROM, TO);
    }

    @Test
    void uploadingAValidFileCreatesItAndRepeatingItReturnsTheSameOne() throws Exception {
        String content = uniqueFile("alpha");
        String created = mvc.perform(post("/reconciliation/settlement-files").contentType(CSV).content(content))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.provider").value("alpha"))
                .andExpect(jsonPath("$.lineCount").value(1))
                .andExpect(jsonPath("$.chargeTotalPaise").value(49_900))
                .andExpect(jsonPath("$.checksum").value(org.hamcrest.Matchers.hasLength(64)))
                .andReturn().getResponse().getContentAsString();

        mvc.perform(post("/reconciliation/settlement-files").contentType(CSV).content(content))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value((String) JsonPath.read(created, "$.id")));
    }

    @Test
    void plainTextIsAcceptedToo() throws Exception {
        mvc.perform(post("/reconciliation/settlement-files").contentType(MediaType.TEXT_PLAIN).content(uniqueFile("bravo")))
                .andExpect(status().isCreated());
    }

    @Test
    void aTruncatedFileIsUnprocessableAndListsWhatIsWrong() throws Exception {
        String truncated = uniqueFile("alpha").replaceAll("END,.*\\n", "");

        mvc.perform(post("/reconciliation/settlement-files").contentType(CSV).content(truncated))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.title").value("Settlement file rejected"))
                .andExpect(jsonPath("$.errors[0]").value(containsString("truncated")))
                .andExpect(jsonPath("$.detail").value(containsString("nothing was imported")));
    }

    @Test
    void everyProblemIsListedWithItsLineNumber() throws Exception {
        String bad = file("alpha", List.of("CHARGE,a:1,sim_1,0,2026-12-31T09:58:12Z"))
                .replace("END,1,0,0", "END,1,0,0").replace(",0,2026-12-31T09:58:12Z", ",0,not-a-time");

        mvc.perform(post("/reconciliation/settlement-files").contentType(CSV).content(bad))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0]").value(containsString("line 3")))
                .andExpect(jsonPath("$.omitted").value(0));
    }

    @Test
    void aFileForAnUnknownProviderIsUnprocessable() throws Exception {
        mvc.perform(post("/reconciliation/settlement-files").contentType(CSV).content(uniqueFile("ghost")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0]").value(containsString("not one of ours")));
    }

    @Test
    void aWrongContentTypeIs415() throws Exception {
        mvc.perform(post("/reconciliation/settlement-files").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void fetchingAsksTheProviderAndImports() throws Exception {
        source.answerWith(uniqueFile("alpha"));

        mvc.perform(post("/reconciliation/settlement-files/fetch").contentType(MediaType.APPLICATION_JSON).content(fetchBody("alpha")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.provider").value("alpha"));

        org.assertj.core.api.Assertions.assertThat(source.asked()).last()
                .isEqualTo(new ScriptedSettlementSource.Asked("alpha", FROM, TO));
    }

    @Test
    void fetchingAFileForAnotherWindowIsUnprocessable() throws Exception {
        source.answerWith(file("alpha", FROM.minusSeconds(86_400), FROM, FROM, List.of()));

        mvc.perform(post("/reconciliation/settlement-files/fetch").contentType(MediaType.APPLICATION_JSON).content(fetchBody("alpha")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0]").value(containsString("was requested")));
    }

    @Test
    void aProviderThatCannotDeliverIsBadGatewayWithAnUnrevealingMessage() throws Exception {
        source.failWith(new SettlementSourceException("the provider's settlement endpoint could not be reached"));

        mvc.perform(post("/reconciliation/settlement-files/fetch").contentType(MediaType.APPLICATION_JSON).content(fetchBody("alpha")))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.detail").value("the provider's settlement endpoint could not be reached"));
    }

    @Test
    void anUnknownProviderIsNotFoundAndAnInvalidRequestIsABadRequest() throws Exception {
        mvc.perform(post("/reconciliation/settlement-files/fetch").contentType(MediaType.APPLICATION_JSON).content(fetchBody("ghost")))
                .andExpect(status().isNotFound());
        mvc.perform(post("/reconciliation/settlement-files/fetch").contentType(MediaType.APPLICATION_JSON).content("{\"provider\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors").isArray());
    }

    @Test
    void filesCanBeListedAndLookedUp() throws Exception {
        String created = mvc.perform(post("/reconciliation/settlement-files").contentType(CSV).content(uniqueFile("charlie")))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.id");

        mvc.perform(get("/reconciliation/settlement-files").param("provider", "charlie"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$[0].provider").value("charlie"));
        mvc.perform(get("/reconciliation/settlement-files/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));
        mvc.perform(get("/reconciliation/settlement-files/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
    }
}