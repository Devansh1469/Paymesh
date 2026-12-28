package com.paymesh.verifier;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * The real application, configured the way it runs (read-only connection, checkpoint file), against a
 * real ledger schema. The scheduler is off so the test decides when verification runs.
 */
@SpringBootTest(properties = {
    "paymesh.verifier.enabled=false",
    "paymesh.verifier.settle-margin=0s",
    "paymesh.verifier.sample-size=3"
})
class VerificationFlowTest {

    private static final LedgerFixture LEDGER = LedgerFixture.create();
    private static final Path CHECKPOINT_DIR;

    static {
        try {
            CHECKPOINT_DIR = Files.createTempDirectory("verifier-test");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void ledgerDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", LEDGER::jdbcUrl);
        registry.add("spring.datasource.username", LedgerFixture::user);
        registry.add("spring.datasource.password", LedgerFixture::password);
        registry.add("paymesh.verifier.checkpoint-file", () -> CHECKPOINT_DIR.resolve("checkpoint.properties").toString());
    }

    @Autowired
    private WebApplicationContext context;

    @Test
    void catchesTamperingAndRecoversWhenTheDataIsRestored() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();

        // Nothing has run yet.
        mvc.perform(get("/verification")).andExpect(status().isNotFound());

        // A healthy ledger passes, and the first run takes a checkpoint.
        Instant oneMinuteAgo = Instant.now().minusSeconds(60);
        LEDGER.capture("payment:1:capture", oneMinuteAgo, 49_900, 998);
        LEDGER.capture("payment:2:capture", oneMinuteAgo, 10_000, 200);
        mvc.perform(post("/verification/run"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PASS"))
                .andExpect(jsonPath("$.checks.length()").value(6));
        mvc.perform(get("/verification")).andExpect(jsonPath("$.status").value("PASS"));

        // One leg is changed: the arithmetic checks and the history check all notice.
        LEDGER.adjustPostings("payment:1:capture", 1, 500);
        mvc.perform(post("/verification/run"))
                .andExpect(jsonPath("$.status").value("FAIL"))
                .andExpect(jsonPath("$.checks[?(@.check == 'GLOBAL_BALANCE')].status").value("FAIL"))
                .andExpect(jsonPath("$.checks[?(@.check == 'ENTRY_BALANCE')].status").value("FAIL"))
                .andExpect(jsonPath("$.checks[?(@.check == 'HISTORY_INTACT')].status").value("FAIL"));
        mvc.perform(get("/verification")).andExpect(jsonPath("$.status").value("FAIL"));

        // Put it back exactly, and the books are clean again.
        LEDGER.adjustPostings("payment:1:capture", 1, -500);
        mvc.perform(post("/verification/run")).andExpect(jsonPath("$.status").value("PASS"));

        // Now rewrite history in a way that keeps every entry balanced: only the history check can see it.
        LEDGER.adjustPostings("payment:2:capture", 2, 100);
        mvc.perform(post("/verification/run"))
                .andExpect(jsonPath("$.status").value("FAIL"))
                .andExpect(jsonPath("$.checks[?(@.check == 'GLOBAL_BALANCE')].status").value("PASS"))
                .andExpect(jsonPath("$.checks[?(@.check == 'ENTRY_BALANCE')].status").value("PASS"))
                .andExpect(jsonPath("$.checks[?(@.check == 'HISTORY_INTACT')].status").value("FAIL"));
    }

    @Test
    void publishesItsStatusAsAMetric() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();

        mvc.perform(get("/actuator/metrics")).andExpect(status().isOk())
                .andExpect(jsonPath("$.names", hasItem("paymesh.verifier.status")));
    }
}