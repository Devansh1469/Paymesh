package com.paymesh.merchant;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * What a merchant does to check a webhook, written from the documentation alone: parse the header, reject an old
 * timestamp, work out HMAC-SHA256(secret, timestamp + "." + rawBody) for every secret it still accepts, and compare
 * in constant time with every v1 value in the header. Unknown parts of the header are ignored, so new signature
 * schemes can be added later without breaking merchants.
 */
final class SignatureVerifier {

    enum Result {
        VALID,
        MALFORMED,
        STALE,
        BAD_SIGNATURE
    }

    private final long toleranceSeconds;

    SignatureVerifier(long toleranceSeconds) {
        this.toleranceSeconds = toleranceSeconds;
    }

    Result verify(List<String> secrets, String header, byte[] rawBody, long nowSeconds) {
        if (header == null || header.isBlank()) {
            return Result.MALFORMED;
        }
        Long timestamp = null;
        List<String> signatures = new ArrayList<>();
        for (String part : header.split(",")) {
            int equals = part.indexOf('=');
            if (equals < 0) {
                return Result.MALFORMED;
            }
            String key = part.substring(0, equals).trim();
            String value = part.substring(equals + 1).trim();
            if (key.equals("t")) {
                try {
                    timestamp = Long.parseLong(value);
                } catch (NumberFormatException e) {
                    return Result.MALFORMED;
                }
            } else if (key.equals("v1")) {
                signatures.add(value);
            }
        }
        if (timestamp == null || signatures.isEmpty()) {
            return Result.MALFORMED;
        }
        if (Math.abs(nowSeconds - timestamp) > toleranceSeconds) {
            return Result.STALE;
        }
        byte[] message = concat((timestamp + ".").getBytes(StandardCharsets.UTF_8), rawBody);
        for (String secret : secrets) {
            byte[] expected = hmacHex(secret, message).getBytes(StandardCharsets.UTF_8);
            for (String candidate : signatures) {
                if (MessageDigest.isEqual(expected, candidate.getBytes(StandardCharsets.UTF_8))) {
                    return Result.VALID;
                }
            }
        }
        return Result.BAD_SIGNATURE;
    }

    static String hmacHex(String secret, byte[] message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(message));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] concat(byte[] first, byte[] second) {
        byte[] joined = new byte[first.length + second.length];
        System.arraycopy(first, 0, joined, 0, first.length);
        System.arraycopy(second, 0, joined, first.length, second.length);
        return joined;
    }
}