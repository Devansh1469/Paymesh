package com.paymesh.payment.domain.webhook;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs webhook bodies. The signature is {@code HMAC-SHA256(secret, timestamp + "." + body)}, and the header is
 * {@code t=<unix seconds>,v1=<hex>}, with one {@code v1} per secret in use (two while a secret is being rotated).
 *
 * <p>Including the timestamp lets a merchant reject an old request that someone captured and replays. The
 * timestamp is that of the attempt, not of the event, so a late retry still verifies.
 */
public final class WebhookSigner {

    public static final String SIGNATURE_HEADER = "Paymesh-Signature";
    private static final String ALGORITHM = "HmacSHA256";

    public String sign(String secret, long timestampSeconds, String body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM));
            byte[] signature = mac.doFinal((timestampSeconds + "." + body).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(signature);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot compute a webhook signature", e);
        }
    }

    public String header(long timestampSeconds, String body, List<String> secrets) {
        if (secrets.isEmpty()) {
            throw new IllegalArgumentException("at least one secret is needed to sign");
        }
        StringBuilder header = new StringBuilder("t=").append(timestampSeconds);
        for (String secret : secrets) {
            header.append(",v1=").append(sign(secret, timestampSeconds, body));
        }
        return header.toString();
    }
}