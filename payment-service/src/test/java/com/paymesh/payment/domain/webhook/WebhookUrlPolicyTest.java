package com.paymesh.payment.domain.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WebhookUrlPolicyTest {

    /** Names resolve through a fixed table, and IP literals resolve to themselves. No test touches DNS. */
    private static final HostResolver RESOLVER = host -> {
        switch (host) {
            case "merchant.example.com":
                return List.of(InetAddress.getByName("203.0.113.10"));
            case "internal.example.com":
                return List.of(InetAddress.getByName("10.1.2.3"));
            case "mixed.example.com":
                return List.of(InetAddress.getByName("203.0.113.10"), InetAddress.getByName("192.168.0.9"));
            default:
                if (host.matches("[0-9.]+|\\[[0-9a-fA-F:]+]")) {
                    return List.of(InetAddress.getByName(host));
                }
                throw new UnknownHostException(host);
        }
    };

    private final WebhookUrlPolicy strict = new WebhookUrlPolicy(false, false, RESOLVER);

    private static void rejects(WebhookUrlPolicy policy, String url, String reason) {
        assertThatThrownBy(() -> policy.validate(url))
                .isInstanceOf(WebhookValidationException.class)
                .hasMessageContaining(reason);
    }

    @Test
    void acceptsAnHttpsUrlOnAPublicHost() {
        assertThatCode(() -> strict.validate("https://merchant.example.com/webhooks/paymesh")).doesNotThrowAnyException();
    }

    @Test
    void acceptsAPortAndAQueryString() {
        assertThatCode(() -> strict.validate("https://merchant.example.com:8443/hook?source=paymesh")).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://8.8.8.8/hook", "https://1.1.1.1/hook", "https://[2606:4700:4700::1111]/hook"})
    void acceptsPublicAddressLiterals(String url) {
        assertThatCode(() -> strict.validate(url)).doesNotThrowAnyException();
    }

    @Test
    void plainHttpIsRefusedUnlessAllowed() {
        rejects(strict, "http://merchant.example.com/hook", "https");
        assertThatCode(() -> new WebhookUrlPolicy(true, false, RESOLVER).validate("http://merchant.example.com/hook"))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://merchant.example.com/hook", "file:///etc/passwd", "gopher://merchant.example.com/"})
    void otherSchemesAreRefusedEvenWhenHttpIsAllowed(String url) {
        rejects(new WebhookUrlPolicy(true, true, RESOLVER), url, "https");
    }

    @Test
    void credentialsInTheUrlAreRefused() {
        rejects(strict, "https://user:pass@merchant.example.com/hook", "credentials");
    }

    @Test
    void aMissingOrRelativeUrlIsRefused() {
        rejects(strict, null, "required");
        rejects(strict, "  ", "required");
        rejects(strict, "/hook", "absolute");
        rejects(strict, "not a url", "valid");
    }

    @Test
    void aUrlWithoutAHostIsRefused() {
        rejects(strict, "https:///hook", "host");
    }

    @Test
    void anOverlongUrlIsRefused() {
        rejects(strict, "https://merchant.example.com/" + "a".repeat(2_100), "at most 2048");
    }

    @Test
    void aHostThatCannotBeResolvedIsRefusedEvenWhenPrivateAddressesAreAllowed() {
        rejects(strict, "https://does-not-exist.example.com/hook", "cannot be resolved");
        rejects(new WebhookUrlPolicy(true, true, RESOLVER), "http://does-not-exist.example.com/hook", "cannot be resolved");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "https://10.0.0.1/hook",
        "https://172.16.5.5/hook",
        "https://192.168.1.1/hook",
        "https://127.0.0.1/hook",
        "https://169.254.169.254/latest/meta-data/",
        "https://0.0.0.0/hook",
        "https://100.64.0.1/hook",
        "https://198.18.0.1/hook",
        "https://224.0.0.1/hook",
        "https://240.0.0.1/hook",
        "https://255.255.255.255/hook",
        "https://[::1]/hook",
        "https://[fc00::1]/hook",
        "https://[fd12:3456:789a::1]/hook",
        "https://[fe80::1]/hook",
        "https://[64:ff9b::7f00:1]/hook"
    })
    void privateAndInternalAddressesAreRefused(String url) {
        rejects(strict, url, "private or internal");
    }

    @Test
    void aNameThatResolvesToAnInternalAddressIsRefused() {
        rejects(strict, "https://internal.example.com/hook", "10.1.2.3");
    }

    @Test
    void aNameThatResolvesToAnythingInternalIsRefusedEvenIfItAlsoResolvesToAPublicAddress() {
        rejects(strict, "https://mixed.example.com/hook", "192.168.0.9");
    }

    @Test
    void privateAddressesAreAcceptedWhenExplicitlyAllowed() {
        WebhookUrlPolicy relaxed = new WebhookUrlPolicy(true, true, RESOLVER);

        assertThatCode(() -> relaxed.validate("http://127.0.0.1:8084/hooks/demo")).doesNotThrowAnyException();
        assertThatCode(() -> relaxed.validate("http://internal.example.com/hook")).doesNotThrowAnyException();
    }

    @Test
    void classifiesAddressesDirectly() throws Exception {
        assertThat(WebhookUrlPolicy.isPublic(InetAddress.getByName("203.0.113.10"))).isTrue();
        assertThat(WebhookUrlPolicy.isPublic(InetAddress.getByName("172.32.0.1"))).isTrue(); // just outside 172.16.0.0/12
        assertThat(WebhookUrlPolicy.isPublic(InetAddress.getByName("172.31.255.255"))).isFalse();
        assertThat(WebhookUrlPolicy.isPublic(InetAddress.getByName("100.128.0.1"))).isTrue(); // just outside 100.64.0.0/10
    }
}