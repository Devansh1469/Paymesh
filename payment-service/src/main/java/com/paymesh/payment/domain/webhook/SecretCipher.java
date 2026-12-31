package com.paymesh.payment.domain.webhook;

/** Port for protecting signing secrets at rest. The associated data binds a ciphertext to the row it belongs to. */
public interface SecretCipher {

    String encrypt(String plaintext, String associatedData);

    /** @throws IllegalStateException if the ciphertext is damaged, belongs to another row, or the key is wrong */
    String decrypt(String ciphertext, String associatedData);
}