package com.paymesh.payment.adapter.out.crypto;

import com.paymesh.payment.domain.webhook.SecretCipher;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-256-GCM with a fresh random nonce for every encryption. The associated data is authenticated but not
 * stored: decrypting with different data fails, so a ciphertext copied onto another row is useless. The stored
 * form is base64(nonce || ciphertext || tag).
 *
 * <p>The key is derived from a configured passphrase with SHA-256. That is acceptable only because the
 * passphrase is meant to be long and random, which is why short ones are refused. It is not a way to turn a
 * human password into a key.
 */
public final class AesGcmSecretCipher implements SecretCipher {

    private static final int MIN_KEY_MATERIAL_LENGTH = 16;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public AesGcmSecretCipher(String keyMaterial) {
        if (keyMaterial == null || keyMaterial.length() < MIN_KEY_MATERIAL_LENGTH) {
            throw new IllegalArgumentException(
                    "the secret encryption key must be at least " + MIN_KEY_MATERIAL_LENGTH + " characters");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(keyMaterial.getBytes(StandardCharsets.UTF_8));
            this.key = new SecretKeySpec(digest, "AES");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is guaranteed by the JDK", e);
        }
    }

    @Override
    public String encrypt(String plaintext, String associatedData) {
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(nonce.length + encrypted.length)
                    .put(nonce)
                    .put(encrypted)
                    .array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot encrypt a secret", e);
        }
    }

    @Override
    public String decrypt(String ciphertext, String associatedData) {
        try {
            byte[] bytes = Base64.getDecoder().decode(ciphertext);
            if (bytes.length <= NONCE_BYTES) {
                throw new IllegalStateException("secret cannot be decrypted: too short");
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, bytes, 0, NONCE_BYTES));
            cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(bytes, NONCE_BYTES, bytes.length - NONCE_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("secret cannot be decrypted (wrong key, wrong row, or damaged)", e);
        }
    }
}