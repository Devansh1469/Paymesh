package com.paymesh.payment.application.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.domain.webhook.SecretCipher;
import com.paymesh.payment.domain.webhook.WebhookEndpoint;
import com.paymesh.payment.domain.webhook.WebhookEndpointRepository;
import com.paymesh.payment.domain.webhook.WebhookEventType;
import com.paymesh.payment.domain.webhook.WebhookValidationException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class WebhookEndpointServiceTest extends PostgresTestSupport {

    @Autowired
    private WebhookEndpointService service;

    @Autowired
    private WebhookEndpointRepository repository;

    @Autowired
    private SecretCipher cipher;

    @Autowired
    private Clock clock;

    private final String merchant = "m-" + UUID.randomUUID();

    private CreatedEndpoint create(String url, String... eventTypes) {
        return service.create(new CreateEndpointCommand(merchant, url, Set.of(eventTypes)));
    }

    @Test
    void createsAnEndpointAndShowsTheSecretOnce() {
        CreatedEndpoint created = create("http://127.0.0.1:9/hook");

        assertThat(created.secret()).startsWith("whsec_");
        assertThat(created.endpoint().enabled()).isTrue();
        assertThat(created.endpoint().eventTypes()).isEmpty();
    }

    @Test
    void theSecretIsStoredEncryptedAndDecryptsToWhatWasShown() {
        CreatedEndpoint created = create("http://127.0.0.1:9/hook");

        WebhookEndpoint stored = repository.findById(created.endpoint().id()).orElseThrow();

        assertThat(stored.secretCiphertext()).isNotEqualTo(created.secret()).doesNotContain(created.secret());
        assertThat(cipher.decrypt(stored.secretCiphertext(), stored.id().toString())).isEqualTo(created.secret());
    }

    @Test
    void aStoredSecretDoesNotDecryptAsAnotherEndpointsSecret() {
        CreatedEndpoint first = create("http://127.0.0.1:9/first");
        CreatedEndpoint second = create("http://127.0.0.1:9/second");

        assertThatThrownBy(() -> cipher.decrypt(
                        repository.findById(first.endpoint().id()).orElseThrow().secretCiphertext(), second.endpoint().id().toString()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void everyEndpointGetsItsOwnSecret() {
        assertThat(create("http://127.0.0.1:9/a").secret()).isNotEqualTo(create("http://127.0.0.1:9/b").secret());
    }

    @Test
    void subscribesToTheNamedEventTypes() {
        CreatedEndpoint created = create("http://127.0.0.1:9/hook", "payment.succeeded", "refund.failed");

        assertThat(created.endpoint().eventTypes())
                .containsExactlyInAnyOrder(WebhookEventType.PAYMENT_SUCCEEDED, WebhookEventType.REFUND_FAILED);
    }

    @Test
    void anUnknownEventTypeIsRefusedAndTheMessageListsTheKnownOnes() {
        assertThatThrownBy(() -> create("http://127.0.0.1:9/hook", "payment.exploded"))
                .isInstanceOf(WebhookValidationException.class)
                .hasMessageContaining("payment.exploded")
                .hasMessageContaining("payment.succeeded");
    }

    @Test
    void anUnacceptableUrlIsRefused() {
        assertThatThrownBy(() -> create("ftp://example.com/hook")).isInstanceOf(WebhookValidationException.class);
        assertThatThrownBy(() -> create("http://user:pass@127.0.0.1/hook")).isInstanceOf(WebhookValidationException.class);
    }

    @Test
    void theSameUrlTwiceIsAConflict() {
        create("http://127.0.0.1:9/hook");

        assertThatThrownBy(() -> create("http://127.0.0.1:9/hook")).isInstanceOf(WebhookConflictException.class);
    }

    @Test
    void aMerchantCannotHaveMoreEndpointsThanTheLimit() {
        for (int i = 0; i < 10; i++) {
            create("http://127.0.0.1:9/hook-" + i);
        }

        assertThatThrownBy(() -> create("http://127.0.0.1:9/one-too-many"))
                .isInstanceOf(WebhookValidationException.class)
                .hasMessageContaining("at most 10");
    }

    @Test
    void rotatingIssuesANewSecretAndKeepsTheOldOneForTheOverlap() {
        CreatedEndpoint created = create("http://127.0.0.1:9/hook");

        CreatedEndpoint rotated = service.rotateSecret(created.endpoint().id(), merchant, Duration.ofHours(2));

        assertThat(rotated.secret()).isNotEqualTo(created.secret());
        List<String> signing = repository.findById(created.endpoint().id()).orElseThrow().signingCiphertexts(clock.instant());
        assertThat(signing).hasSize(2);
        assertThat(cipher.decrypt(signing.get(0), created.endpoint().id().toString())).isEqualTo(rotated.secret());
        assertThat(cipher.decrypt(signing.get(1), created.endpoint().id().toString())).isEqualTo(created.secret());
    }

    @Test
    void theOverlapDefaultsToTheConfiguredOne() {
        CreatedEndpoint created = create("http://127.0.0.1:9/hook");

        CreatedEndpoint rotated = service.rotateSecret(created.endpoint().id(), merchant, null);

        assertThat(rotated.endpoint().previousSecretExpiresAt()).isAfter(clock.instant().plus(Duration.ofHours(23)));
    }

    @Test
    void anOverlapOutsideTheAllowedRangeIsRefused() {
        CreatedEndpoint created = create("http://127.0.0.1:9/hook");

        assertThatThrownBy(() -> service.rotateSecret(created.endpoint().id(), merchant, Duration.ofSeconds(10)))
                .isInstanceOf(WebhookValidationException.class);
        assertThatThrownBy(() -> service.rotateSecret(created.endpoint().id(), merchant, Duration.ofDays(8)))
                .isInstanceOf(WebhookValidationException.class);
    }

    @Test
    void disablingAndEnablingAreStored() {
        CreatedEndpoint created = create("http://127.0.0.1:9/hook");

        assertThat(service.setEnabled(created.endpoint().id(), merchant, false).enabled()).isFalse();
        assertThat(repository.findById(created.endpoint().id())).get().extracting(WebhookEndpoint::enabled).isEqualTo(false);
        assertThat(service.setEnabled(created.endpoint().id(), merchant, true).enabled()).isTrue();
    }

    @Test
    void anotherMerchantsEndpointLooksLikeOneThatDoesNotExist() {
        CreatedEndpoint created = create("http://127.0.0.1:9/hook");

        assertThatThrownBy(() -> service.rotateSecret(created.endpoint().id(), "someone-else", null))
                .isInstanceOf(WebhookNotFoundException.class);
        assertThatThrownBy(() -> service.setEnabled(created.endpoint().id(), "someone-else", false))
                .isInstanceOf(WebhookNotFoundException.class);
        assertThatThrownBy(() -> service.setEnabled(UUID.randomUUID(), merchant, false)).isInstanceOf(WebhookNotFoundException.class);
    }

    @Test
    void listsOnlyThisMerchantsEndpoints() {
        CreatedEndpoint mine = create("http://127.0.0.1:9/hook");
        service.create(new CreateEndpointCommand("m-other-" + UUID.randomUUID(), "http://127.0.0.1:9/hook", null));

        assertThat(service.list(merchant)).extracting(WebhookEndpoint::id).containsExactly(mine.endpoint().id());
    }
}