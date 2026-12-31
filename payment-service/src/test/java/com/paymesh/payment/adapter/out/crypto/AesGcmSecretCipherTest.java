package com.paymesh.payment.adapter.out.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import org.junit.jupiter.api.Test;

class AesGcmSecretCipherTest {

    private static final String KEY = "a-long-random-test-key-0123456789";

    private final AesGcmSecretCipher cipher = new AesGcmSecretCipher(KEY);

    @Test
    void decryptsWhatItEncrypted() {
        assertThat(cipher.decrypt(cipher.encrypt("whsec_secret", "endpoint-1"), "endpoint-1")).isEqualTo("whsec_secret");
    }

    @Test
    void handlesNonAsciiText() {
        assertThat(cipher.decrypt(cipher.encrypt("sécret-₹", "endpoint-1"), "endpoint-1")).isEqualTo("sécret-₹");
    }

    @Test
    void theCiphertextDoesNotContainThePlaintext() {
        assertThat(cipher.encrypt("whsec_secret", "endpoint-1")).doesNotContain("whsec_secret");
    }

    @Test
    void encryptingTwiceGivesDifferentCiphertexts() {
        assertThat(cipher.encrypt("whsec_secret", "endpoint-1")).isNotEqualTo(cipher.encrypt("whsec_secret", "endpoint-1"));
    }

    @Test
    void aCiphertextDoesNotDecryptForAnotherRow() {
        String ciphertext = cipher.encrypt("whsec_secret", "endpoint-1");

        assertThatThrownBy(() -> cipher.decrypt(ciphertext, "endpoint-2")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aWrongKeyCannotDecrypt() {
        String ciphertext = cipher.encrypt("whsec_secret", "endpoint-1");

        assertThatThrownBy(() -> new AesGcmSecretCipher("a-different-long-random-key-99999").decrypt(ciphertext, "endpoint-1"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aTamperedCiphertextIsDetected() {
        byte[] bytes = Base64.getDecoder().decode(cipher.encrypt("whsec_secret", "endpoint-1"));
        bytes[bytes.length - 1] ^= 1;

        assertThatThrownBy(() -> cipher.decrypt(Base64.getEncoder().encodeToString(bytes), "endpoint-1"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void garbageIsAnErrorNotACrash() {
        assertThatThrownBy(() -> cipher.decrypt("not base64!!", "endpoint-1")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cipher.decrypt("AAAA", "endpoint-1")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aShortKeyIsRefused() {
        assertThatThrownBy(() -> new AesGcmSecretCipher("short")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AesGcmSecretCipher(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void secretsFitTheirColumn() {
        // The longest secret we generate, encrypted, must fit VARCHAR(255).
        String secret = new RandomSecretGenerator().generate();

        assertThat(cipher.encrypt(secret, "00000000-0000-0000-0000-000000000000").length()).isLessThan(255);
        assertThat(secret).startsWith("whsec_").hasSize(6 + 43);
    }
}