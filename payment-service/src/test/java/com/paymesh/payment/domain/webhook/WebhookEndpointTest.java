package com.paymesh.payment.domain.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.payment.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WebhookEndpointTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T10:00:00Z"));

    private WebhookEndpoint endpoint(Set<WebhookEventType> types) {
        return WebhookEndpoint.create(UUID.randomUUID(), "merchant-1", "https://example.com/hook", types, "cipher-1", clock);
    }

    @Test
    void anEndpointThatNamesNoEventTypesReceivesEveryEvent() {
        WebhookEndpoint all = endpoint(Set.of());

        for (WebhookEventType type : WebhookEventType.values()) {
            assertThat(all.subscribesTo(type)).isTrue();
        }
    }

    @Test
    void anEndpointReceivesOnlyTheEventTypesItNamed() {
        WebhookEndpoint refundsOnly = endpoint(EnumSet.of(WebhookEventType.REFUND_SUCCEEDED, WebhookEventType.REFUND_FAILED));

        assertThat(refundsOnly.subscribesTo(WebhookEventType.REFUND_SUCCEEDED)).isTrue();
        assertThat(refundsOnly.subscribesTo(WebhookEventType.PAYMENT_SUCCEEDED)).isFalse();
    }

    @Test
    void aNewEndpointIsEnabledAndSignsWithItsOneSecret() {
        WebhookEndpoint created = endpoint(Set.of());

        assertThat(created.enabled()).isTrue();
        assertThat(created.signingCiphertexts(clock.instant())).containsExactly("cipher-1");
    }

    @Test
    void afterARotationBothSecretsSignUntilTheOverlapEnds() {
        WebhookEndpoint rotated = endpoint(Set.of()).rotated("cipher-2", Duration.ofHours(24), clock);

        assertThat(rotated.signingCiphertexts(clock.instant())).containsExactly("cipher-2", "cipher-1");
        assertThat(rotated.signingCiphertexts(clock.instant().plus(Duration.ofHours(23)))).containsExactly("cipher-2", "cipher-1");
        assertThat(rotated.signingCiphertexts(clock.instant().plus(Duration.ofHours(24)))).containsExactly("cipher-2");
    }

    @Test
    void aSecondRotationDropsTheOldestSecret() {
        WebhookEndpoint twice = endpoint(Set.of()).rotated("cipher-2", Duration.ofHours(24), clock).rotated("cipher-3", Duration.ofHours(24), clock);

        assertThat(twice.signingCiphertexts(clock.instant())).containsExactly("cipher-3", "cipher-2");
    }

    @Test
    void disablingAndEnablingKeepsEverythingElse() {
        WebhookEndpoint original = endpoint(EnumSet.of(WebhookEventType.PAYMENT_FAILED));

        WebhookEndpoint disabled = original.withEnabled(false, clock);

        assertThat(disabled.enabled()).isFalse();
        assertThat(disabled.withEnabled(true, clock)).usingRecursiveComparison().isEqualTo(original);
    }

    @Test
    void rejectsInvalidFields() {
        assertThatThrownBy(() -> WebhookEndpoint.create(UUID.randomUUID(), " ", "https://example.com", Set.of(), "c", clock))
                .isInstanceOf(WebhookValidationException.class);
        assertThatThrownBy(() -> WebhookEndpoint.create(UUID.randomUUID(), "m", "", Set.of(), "c", clock))
                .isInstanceOf(WebhookValidationException.class);
    }

    @Test
    void aPreviousSecretAndItsExpiryGoTogether() {
        Instant now = clock.instant();

        assertThatThrownBy(() -> new WebhookEndpoint(UUID.randomUUID(), "m", "https://example.com", Set.of(), true, "c", "old", null, now, now))
                .isInstanceOf(WebhookValidationException.class);
    }
}