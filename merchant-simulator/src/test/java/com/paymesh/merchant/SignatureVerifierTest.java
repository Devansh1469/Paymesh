package com.paymesh.merchant;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.merchant.SignatureVerifier.Result;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class SignatureVerifierTest {

    private static final long NOW = 1_700_000_000L;
    private static final byte[] BODY = "{\"id\":\"evt\",\"note\":\"₹499\"}".getBytes(StandardCharsets.UTF_8);

    private final SignatureVerifier verifier = new SignatureVerifier(300);

    private static String sign(String secret, long timestamp, byte[] body) {
        byte[] prefix = (timestamp + ".").getBytes(StandardCharsets.UTF_8);
        byte[] message = new byte[prefix.length + body.length];
        System.arraycopy(prefix, 0, message, 0, prefix.length);
        System.arraycopy(body, 0, message, prefix.length, body.length);
        return SignatureVerifier.hmacHex(secret, message);
    }

    private static String header(long timestamp, String... signatures) {
        StringBuilder header = new StringBuilder("t=" + timestamp);
        for (String signature : signatures) {
            header.append(",v1=").append(signature);
        }
        return header.toString();
    }

    @Test
    void theHmacPrimitiveMatchesTheRfc4231TestVector() {
        // RFC 4231, test case 2: a published value, so this does not depend on our own signer.
        assertThat(SignatureVerifier.hmacHex("Jefe", "what do ya want for nothing?".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843");
    }

    @Test
    void acceptsAFreshCorrectlySignedBody() {
        assertThat(verifier.verify(List.of("whsec_a"), header(NOW, sign("whsec_a", NOW, BODY)), BODY, NOW)).isEqualTo(Result.VALID);
    }

    @Test
    void rejectsAWrongSecret() {
        assertThat(verifier.verify(List.of("whsec_other"), header(NOW, sign("whsec_a", NOW, BODY)), BODY, NOW))
                .isEqualTo(Result.BAD_SIGNATURE);
    }

    @Test
    void rejectsABodyThatWasChangedAfterSigning() {
        byte[] tampered = "{\"id\":\"evt\",\"note\":\"₹999\"}".getBytes(StandardCharsets.UTF_8);

        assertThat(verifier.verify(List.of("whsec_a"), header(NOW, sign("whsec_a", NOW, BODY)), tampered, NOW))
                .isEqualTo(Result.BAD_SIGNATURE);
    }

    @Test
    void rejectsATimestampThatWasChangedAfterSigning() {
        assertThat(verifier.verify(List.of("whsec_a"), header(NOW + 10, sign("whsec_a", NOW, BODY)), BODY, NOW))
                .isEqualTo(Result.BAD_SIGNATURE);
    }

    @Test
    void rejectsAnOldRequestEvenWithAValidSignatureAndAFutureOneToo() {
        String old = header(NOW - 301, sign("whsec_a", NOW - 301, BODY));
        String future = header(NOW + 301, sign("whsec_a", NOW + 301, BODY));

        assertThat(verifier.verify(List.of("whsec_a"), old, BODY, NOW)).isEqualTo(Result.STALE);
        assertThat(verifier.verify(List.of("whsec_a"), future, BODY, NOW)).isEqualTo(Result.STALE);
        assertThat(verifier.verify(List.of("whsec_a"), header(NOW - 300, sign("whsec_a", NOW - 300, BODY)), BODY, NOW))
                .isEqualTo(Result.VALID); // exactly at the edge of the window
    }

    @Test
    void acceptsAnyOfSeveralSignaturesAndAnyOfSeveralSecrets() {
        // During a rotation the header carries one v1 per secret, and a merchant may still accept both.
        String twoSignatures = header(NOW, sign("whsec_new", NOW, BODY), sign("whsec_old", NOW, BODY));

        assertThat(verifier.verify(List.of("whsec_old"), twoSignatures, BODY, NOW)).isEqualTo(Result.VALID);
        assertThat(verifier.verify(List.of("whsec_new"), twoSignatures, BODY, NOW)).isEqualTo(Result.VALID);
        assertThat(verifier.verify(List.of("whsec_unrelated", "whsec_old"), twoSignatures, BODY, NOW)).isEqualTo(Result.VALID);
        assertThat(verifier.verify(List.of("whsec_unrelated"), twoSignatures, BODY, NOW)).isEqualTo(Result.BAD_SIGNATURE);
    }

    @Test
    void ignoresPartsOfTheHeaderItDoesNotKnow() {
        String withFutureScheme = header(NOW, sign("whsec_a", NOW, BODY)) + ",v2=something-new";

        assertThat(verifier.verify(List.of("whsec_a"), withFutureScheme, BODY, NOW)).isEqualTo(Result.VALID);
    }

    @Test
    void rejectsAMalformedOrMissingHeader() {
        for (String bad : new String[] {null, "", "  ", "garbage", "t=abc,v1=00", "v1=00", "t=1700000000"}) {
            assertThat(verifier.verify(List.of("whsec_a"), bad, BODY, NOW)).as("header: %s", bad).isEqualTo(Result.MALFORMED);
        }
    }

    @Test
    void withNoSecretsConfiguredNothingIsAccepted() {
        assertThat(verifier.verify(List.of(), header(NOW, sign("whsec_a", NOW, BODY)), BODY, NOW)).isEqualTo(Result.BAD_SIGNATURE);
    }
}