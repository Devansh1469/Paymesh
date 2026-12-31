package com.paymesh.payment.domain.webhook;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.List;

/**
 * Decides whether we are willing to send requests to a merchant-supplied URL. We are about to make HTTP
 * requests to addresses strangers choose, so unless told otherwise the URL must use https, carry no
 * credentials, and resolve only to public addresses. Without the last rule, a merchant could point us at
 * our own database, ledger or cloud metadata service (server-side request forgery).
 *
 * <p>Every address the host resolves to is checked, so a name that also resolves to an internal address is
 * refused. Resolution can change between this check and a delivery, so the delivery worker checks again
 * just before connecting; a determined attacker controlling DNS can still win that small race, which is
 * why production should also restrict this service's network egress (ADR-0019).
 */
public final class WebhookUrlPolicy {

    private static final int MAX_URL_LENGTH = 2048;

    private final boolean allowInsecureHttp;
    private final boolean allowPrivateAddresses;
    private final HostResolver resolver;

    public WebhookUrlPolicy(boolean allowInsecureHttp, boolean allowPrivateAddresses, HostResolver resolver) {
        this.allowInsecureHttp = allowInsecureHttp;
        this.allowPrivateAddresses = allowPrivateAddresses;
        this.resolver = resolver;
    }

    /** @throws WebhookValidationException saying what is wrong with the URL */
    public void validate(String url) {
        if (url == null || url.isBlank()) {
            throw new WebhookValidationException("url is required");
        }
        if (url.length() > MAX_URL_LENGTH) {
            throw new WebhookValidationException("url must be at most " + MAX_URL_LENGTH + " characters");
        }
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new WebhookValidationException("url is not a valid URL");
        }
        String scheme = uri.getScheme();
        if (scheme == null) {
            throw new WebhookValidationException("url must be absolute, for example https://example.com/webhooks");
        }
        boolean https = scheme.equalsIgnoreCase("https");
        boolean http = scheme.equalsIgnoreCase("http");
        if (!https && !(http && allowInsecureHttp)) {
            throw new WebhookValidationException("url must use https");
        }
        if (uri.getRawUserInfo() != null) {
            throw new WebhookValidationException("url must not contain credentials");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new WebhookValidationException("url must have a host");
        }
        requirePublic(host);
    }

    private void requirePublic(String host) {
        List<InetAddress> addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (UnknownHostException e) {
            throw new WebhookValidationException("host '" + host + "' cannot be resolved");
        }
        if (addresses.isEmpty()) {
            throw new WebhookValidationException("host '" + host + "' cannot be resolved");
        }
        if (allowPrivateAddresses) {
            return;
        }
        for (InetAddress address : addresses) {
            if (!isPublic(address)) {
                throw new WebhookValidationException(
                        "url resolves to a private or internal address (" + address.getHostAddress() + ")");
            }
        }
    }

    /** True for an address that is routable on the public internet. Conservative: ranges reserved for any other use are refused. */
    static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return false;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int first = bytes[0] & 0xFF;
            int second = bytes[1] & 0xFF;
            int third = bytes[2] & 0xFF;
            if (first == 0) {
                return false; // "this network"
            }
            if (first == 100 && second >= 64 && second <= 127) {
                return false; // carrier-grade NAT
            }
            if (first == 192 && second == 0 && third == 0) {
                return false; // IETF protocol assignments
            }
            if (first == 198 && (second == 18 || second == 19)) {
                return false; // benchmarking
            }
            return first < 240; // 240.0.0.0 and up: reserved, and the broadcast address
        }
        if ((bytes[0] & 0xFE) == 0xFC) {
            return false; // unique local addresses, fc00::/7
        }
        // NAT64, 64:ff9b::/96, carries an IPv4 address that may be a private one.
        boolean nat64 = bytes[0] == 0x00 && bytes[1] == 0x64 && (bytes[2] & 0xFF) == 0xFF && (bytes[3] & 0xFF) == 0x9B;
        for (int i = 4; nat64 && i < 12; i++) {
            nat64 = bytes[i] == 0;
        }
        return !nat64;
    }
}