package com.paymesh.payment.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.domain.webhook.WebhookEndpoint;
import com.paymesh.payment.domain.webhook.WebhookEndpointRepository;
import com.paymesh.payment.domain.webhook.WebhookEventType;
import java.time.Clock;
import java.time.Duration;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class JdbcWebhookEndpointRepositoryTest extends PostgresTestSupport {

    @Autowired
    private WebhookEndpointRepository repository;

    @Autowired
    private Clock clock;

    private final String merchant = "m-" + UUID.randomUUID();

    private WebhookEndpoint endpoint(String url, Set<WebhookEventType> types) {
        return endpoint(url, types, clock);
    }

    private WebhookEndpoint endpoint(
            String url,
            Set<WebhookEventType> types,
            Clock creationClock) {

        return WebhookEndpoint.create(
                UUID.randomUUID(),
                merchant,
                url,
                types,
                "cipher",
                creationClock);
    }

    @Test
    void roundTripsAnEndpointWithItsEventTypes() {
        WebhookEndpoint endpoint = endpoint("https://example.com/a",
                EnumSet.of(WebhookEventType.PAYMENT_SUCCEEDED, WebhookEventType.REFUND_FAILED));

        assertThat(repository.insert(endpoint)).isTrue();

        assertThat(repository.findById(endpoint.id())).contains(endpoint);
    }

    @Test
    void roundTripsAnEndpointThatReceivesEveryEvent() {
        WebhookEndpoint endpoint = endpoint("https://example.com/all", Set.of());
        repository.insert(endpoint);

        assertThat(repository.findById(endpoint.id())).get()
                .satisfies(found -> assertThat(found.eventTypes()).isEmpty());
    }

    @Test
    void roundTripsARotatedEndpoint() {
        WebhookEndpoint rotated = endpoint("https://example.com/rotated", Set.of()).rotated("cipher-2",
                Duration.ofHours(6), clock);
        repository.insert(rotated);

        assertThat(repository.findById(rotated.id())).contains(rotated);
    }

    @Test
    void aMerchantCannotRegisterTheSameUrlTwice() {
        assertThat(repository.insert(endpoint("https://example.com/dup", Set.of()))).isTrue();

        assertThat(repository.insert(endpoint("https://example.com/dup", Set.of()))).isFalse();
        assertThat(repository.countByMerchant(merchant)).isEqualTo(1);
    }

    @Test
    void twoMerchantsCanUseTheSameUrl() {
        WebhookEndpoint other = WebhookEndpoint.create(UUID.randomUUID(), "m-other-" + UUID.randomUUID(),
                "https://example.com/shared", Set.of(), "c", clock);
        repository.insert(endpoint("https://example.com/shared", Set.of()));

        assertThat(repository.insert(other)).isTrue();
    }

    @Test
    void listsOldestFirstAndOnlyEnabledOnesForFanOut() {
        WebhookEndpoint first = endpoint(
                "https://example.com/1",
                Set.of());

        WebhookEndpoint second = endpoint(
                "https://example.com/2",
                Set.of(),
                Clock.offset(clock, Duration.ofSeconds(1)));

        repository.insert(first);
        repository.insert(second);

        repository.update(second.withEnabled(false, clock));

        assertThat(repository.findByMerchant(merchant))
                .extracting(WebhookEndpoint::id)
                .containsExactly(first.id(), second.id());

        assertThat(repository.findEnabledByMerchant(merchant))
                .extracting(WebhookEndpoint::id)
                .containsExactly(first.id());
    }

    @Test
    void updateStoresTheSecretsAndTheEnabledFlag() {
        WebhookEndpoint endpoint = endpoint("https://example.com/update", Set.of());
        repository.insert(endpoint);

        WebhookEndpoint changed = endpoint.rotated("cipher-2", Duration.ofHours(1), clock).withEnabled(false, clock);
        repository.update(changed);

        assertThat(repository.findById(endpoint.id())).contains(changed);
    }

    @Test
    void anUnknownEndpointIsEmpty() {
        assertThat(repository.findById(UUID.randomUUID())).isEmpty();
    }
}