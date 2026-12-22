package com.paymesh.ledger.adapter.in.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get; // Builds HTTP GET requests for controller tests.
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post; // Builds HTTP POST requests for controller tests.
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header; // Verifies HTTP response headers.
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath; // Verifies values in JSON response bodies using JSONPath expressions.
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status; // Verifies HTTP response status codes.

import com.jayway.jsonpath.JsonPath; // Reads and extracts values from JSON documents using JSONPath expressions.
import com.paymesh.ledger.PostgresTestSupport; // Provides shared PostgreSQL database setup and support for integration tests.
import java.util.UUID; // Represents universally unique identifiers, used for account and transaction IDs.
import org.junit.jupiter.api.BeforeEach; // Marks a method to run before each test method.
import org.junit.jupiter.api.Test; // Marks a method as a JUnit test case.
import org.springframework.beans.factory.annotation.Autowired; // Injects Spring-managed dependencies into the test class.
import org.springframework.http.MediaType; // Defines HTTP media types such as application/json.
import org.springframework.test.web.servlet.MockMvc; // Simulates HTTP requests and tests controller responses without starting a real server.
import org.springframework.test.web.servlet.setup.MockMvcBuilders; // Builds and configures a MockMvc instance.
import org.springframework.web.context.WebApplicationContext; // Provides access to the Spring application context containing application beans.

class LedgerApiTest extends PostgresTestSupport {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void opensAnAccount() throws Exception {
        mvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON).content(accountJson("MERCHANT")))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.type").value("MERCHANT"));
    }

    @Test
    void duplicateAccountIsAConflict() throws Exception {
        String body = accountJson("MERCHANT");
        mvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());

        mvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void postsAnEntryThenReplaysIt() throws Exception {
        String clearing = openAccount("PSP_CLEARING");
        String merchant = openAccount("MERCHANT");
        String body = entryJson("api-" + UUID.randomUUID(), clearing, merchant, 1000, 1000);

        mvc.perform(post("/journal-entries").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"));
        mvc.perform(post("/journal-entries").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());

        mvc.perform(get("/accounts/{id}/balance", merchant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balancePaise").value(1000));
    }

    @Test
    void reusedReferenceWithDifferentPostingsIsAConflict() throws Exception {
        String clearing = openAccount("PSP_CLEARING");
        String merchant = openAccount("MERCHANT");
        String reference = "api-" + UUID.randomUUID();
        mvc.perform(post("/journal-entries").contentType(MediaType.APPLICATION_JSON)
                        .content(entryJson(reference, clearing, merchant, 1000, 1000)))
                .andExpect(status().isCreated());

        mvc.perform(post("/journal-entries").contentType(MediaType.APPLICATION_JSON)
                        .content(entryJson(reference, clearing, merchant, 2000, 2000)))
                .andExpect(status().isConflict());
    }

    @Test
    void unbalancedEntryIsUnprocessable() throws Exception {
        String clearing = openAccount("PSP_CLEARING");
        String merchant = openAccount("MERCHANT");

        mvc.perform(post("/journal-entries").contentType(MediaType.APPLICATION_JSON)
                        .content(entryJson("api-" + UUID.randomUUID(), clearing, merchant, 1000, 900)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.title").value("Ledger rule violated"));
    }

    @Test
    void invalidRequestShapeReturnsFieldErrors() throws Exception {
        mvc.perform(post("/journal-entries").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reference\":\"\",\"description\":\"\",\"postings\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors").isArray());
    }

    @Test
    void findsAnAccountByOwnerAndType() throws Exception {
        String owner = UUID.randomUUID().toString();
        mvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ownerRef\":\"%s\",\"type\":\"MERCHANT\"}".formatted(owner)))
                .andExpect(status().isCreated());

        mvc.perform(get("/accounts").param("ownerRef", owner).param("type", "MERCHANT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ownerRef").value(owner));
    }

    @Test
    void lookupOfAMissingAccountIsNotFound() throws Exception {
        mvc.perform(get("/accounts").param("ownerRef", UUID.randomUUID().toString()).param("type", "MERCHANT"))
                .andExpect(status().isNotFound());
    }

    @Test
    void unknownAccountIsNotFound() throws Exception {
        mvc.perform(get("/accounts/{id}/balance", UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    private String openAccount(String type) throws Exception {
        String response = mvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
                        .content(accountJson(type)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(response, "$.id");
    }

    private static String accountJson(String type) {
        return "{\"ownerRef\":\"%s\",\"type\":\"%s\"}".formatted(UUID.randomUUID(), type);
    }

    private static String entryJson(String reference, String debitAccount, String creditAccount,
                                    long debitPaise, long creditPaise) {
        return """
                {"reference":"%s","description":"test","postings":[
                  {"accountId":"%s","direction":"DEBIT","amountPaise":%d},
                  {"accountId":"%s","direction":"CREDIT","amountPaise":%d}]}
                """.formatted(reference, debitAccount, debitPaise, creditAccount, creditPaise);
    }
}