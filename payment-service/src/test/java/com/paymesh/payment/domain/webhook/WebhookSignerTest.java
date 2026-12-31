package com.paymesh.payment.domain.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class WebhookSignerTest {

    private final WebhookSigner signer = new WebhookSigner();

    /** The signature as a merchant would work it out from the documentation, without our code. */
    private static String merchantsView(String secret, String message) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void signsTheTimestampAndTheBodyJoinedByADot() throws Exception {
        String body = "{\"id\":\"evt_1\",\"amountPaise\":49900}";

        assertThat(signer.sign("whsec_abc", 1_700_000_000L, body))
                .isEqualTo(merchantsView("whsec_abc", "1700000000." + body));
    }

    @Test
    void theSignatureIsLowercaseHexOfAFullSha256() {
        assertThat(signer.sign("whsec_abc", 1L, "{}")).matches("[0-9a-f]{64}");
    }

    @Test
    void headerCarriesTheTimestampAndOneSignaturePerSecret() throws Exception {
        String header = signer.header(1_700_000_000L, "{}", List.of("current", "previous"));

        assertThat(header).isEqualTo("t=1700000000,v1=" + merchantsView("current", "1700000000.{}")
                + ",v1=" + merchantsView("previous", "1700000000.{}"));
    }

    @Test
    void anyChangeToTheSecretTimestampOrBodyChangesTheSignature() {
        String base = signer.sign("secret", 100L, "{\"a\":1}");

        assertThat(signer.sign("secret", 100L, "{\"a\":1}")).isEqualTo(base);
        assertThat(signer.sign("other", 100L, "{\"a\":1}")).isNotEqualTo(base);
        assertThat(signer.sign("secret", 101L, "{\"a\":1}")).isNotEqualTo(base);
        assertThat(signer.sign("secret", 100L, "{\"a\":2}")).isNotEqualTo(base);
    }

    @Test
    void bodiesWithNonAsciiCharactersAreSignedAsUtf8() throws Exception {
        String body = "{\"note\":\"refund of ₹499\"}";

        assertThat(signer.sign("secret", 5L, body)).isEqualTo(merchantsView("secret", "5." + body));
    }

    @Test
    void signingWithoutASecretIsAMistake() {
        assertThatThrownBy(() -> signer.header(1L, "{}", List.of())).isInstanceOf(IllegalArgumentException.class);
    }
}