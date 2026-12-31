package com.paymesh.merchant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.OptionalInt;
import java.util.random.RandomGenerator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.beans.factory.annotation.Autowired;

/** A merchant's webhook receiver, plus an admin API to make it fail and to see what it received. */
@RestController
class MerchantController {

    /** Five minutes either way, the usual replay window. */
    private static final long TOLERANCE_SECONDS = 300;

    // The envelope puts "id" and "type" first (a documented property of the payload), so the first match of each
    // is the event's own. A real merchant would parse the JSON; this keeps the simulator free of any JSON library.
    private static final Pattern EVENT_ID = Pattern.compile("\"id\"\\s*:\\s*\"([0-9a-fA-F-]{36})\"");
    private static final Pattern EVENT_TYPE = Pattern.compile("\"type\"\\s*:\\s*\"([a-z.]+)\"");

    record ConfigRequest(
            MerchantState.Mode mode, @Min(0) @Max(100) Integer failPercent, List<String> secrets) {}

    private final MerchantState state;
    private final SignatureVerifier verifier;
    private final Clock clock;
    private final RandomGenerator random;

    @Autowired
    MerchantController(MerchantState state, Clock clock, RandomGenerator random) {
        this(state, new SignatureVerifier(TOLERANCE_SECONDS), clock, random);
    }

    MerchantController(MerchantState state, SignatureVerifier verifier, Clock clock, RandomGenerator random) {
        this.state = state;
        this.verifier = verifier;
        this.clock = clock;
        this.random = random;
    }

    @PostMapping("/hooks/{merchant}")
    ResponseEntity<Void> receive(
            @PathVariable String merchant,
            @RequestHeader(value = "Paymesh-Signature", required = false) String signature,
            @RequestHeader(value = "Paymesh-Delivery-Attempt", required = false, defaultValue = "0") int attempt,
            @RequestBody byte[] body) {
        OptionalInt failure = state.failureStatus(random);
        if (failure.isPresent()) {
            return ResponseEntity.status(failure.getAsInt()).build();
        }

        // The signature is checked against the raw bytes, exactly as received.
        SignatureVerifier.Result result = verifier.verify(state.secrets(), signature, body, clock.instant().getEpochSecond());
        if (result != SignatureVerifier.Result.VALID) {
            state.reject(result.name());
            return ResponseEntity.status(result == SignatureVerifier.Result.MALFORMED ? 400 : 401).build();
        }

        String text = new String(body, StandardCharsets.UTF_8);
        Matcher id = EVENT_ID.matcher(text);
        Matcher type = EVENT_TYPE.matcher(text);
        if (!id.find() || !type.find()) {
            state.reject("MALFORMED_BODY");
            return ResponseEntity.badRequest().build();
        }
        // Either way the answer is 200: an event we already have is not an error, it is a retry doing its job.
        state.accept(merchant, id.group(1), type.group(1), attempt, clock.instant());
        return ResponseEntity.ok().build();
    }

    @PutMapping("/admin/config")
    MerchantState.Snapshot configure(@Valid @RequestBody ConfigRequest request) {
        state.configure(request.mode(), request.failPercent(), request.secrets());
        return state.snapshot();
    }

    @GetMapping("/admin/state")
    MerchantState.Snapshot snapshot() {
        return state.snapshot();
    }

    @GetMapping("/admin/received")
    List<MerchantState.Received> received(@RequestParam(required = false) String merchant) {
        return state.accepted(merchant);
    }

    @DeleteMapping("/admin/received")
    MerchantState.Snapshot clear() {
        state.clearReceived();
        return state.snapshot();
    }
}