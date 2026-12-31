package com.paymesh.payment.adapter.out.crypto;

import com.paymesh.payment.application.webhook.SecretGenerator;
import java.security.SecureRandom;
import java.util.Base64;

/** 256 random bits, in a form a merchant can paste into a config file. */
public final class RandomSecretGenerator implements SecretGenerator {

    private final SecureRandom random = new SecureRandom();

    @Override
    public String generate() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return "whsec_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}