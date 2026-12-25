package com.paymesh.payment.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.payment.MutableClock;
import com.paymesh.payment.domain.routing.ProviderStats;
import com.paymesh.payment.domain.routing.ProviderWindows;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterAll;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

class RedisProviderStatsStoreTest {

    // One container for the class. Each test uses its own provider name, so nothing needs cleaning up.
    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
    private static final StringRedisTemplate TEMPLATE;

    static {
        REDIS.start();
        TEMPLATE = templateFor(REDIS.getHost(), REDIS.getFirstMappedPort());
    }

    @AfterAll
    static void stopRedis() {
        if (REDIS != null && REDIS.isRunning()) {
            REDIS.stop();
        }
    }

    private static StringRedisTemplate templateFor(String host, int port) {
        LettuceConnectionFactory factory = new LettuceConnectionFactory(host, port);
        factory.afterPropertiesSet();
        StringRedisTemplate template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
        return template;
    }

    // 10:00:00 sits exactly on a 10-second bucket boundary, which keeps the window maths easy to read.
    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T10:00:00Z"));
    private final RedisProviderStatsStore store = new RedisProviderStatsStore(TEMPLATE, clock);
    private final String provider = "p-" + UUID.randomUUID();

    private ProviderWindows read() {
        return store.read(List.of(provider)).get(provider);
    }

    @Test
    void recordsAndReadsBackCountsAndLatency() {
        store.record(provider, true, 100);
        store.record(provider, true, 200);
        store.record(provider, true, 300);
        store.record(provider, false, 400);

        ProviderWindows windows = read();

        assertThat(windows.recent()).isEqualTo(new ProviderStats(3, 1, 1_000));
        assertThat(windows.extended()).isEqualTo(new ProviderStats(3, 1, 1_000));
    }

    @Test
    void sumsAcrossBuckets() {
        store.record(provider, true, 100);
        clock.advance(Duration.ofSeconds(30));
        store.record(provider, false, 500);

        assertThat(read().recent()).isEqualTo(new ProviderStats(1, 1, 600));
    }

    @Test
    void theRecentWindowForgetsOldTrafficButTheExtendedWindowKeepsIt() {
        store.record(provider, true, 100);

        clock.advance(Duration.ofMinutes(2));

        ProviderWindows windows = read();
        assertThat(windows.recent()).isEqualTo(ProviderStats.EMPTY);
        assertThat(windows.extended()).isEqualTo(new ProviderStats(1, 0, 100));
    }

    @Test
    void theExtendedWindowForgetsToo() {
        store.record(provider, true, 100);

        clock.advance(Duration.ofMinutes(6));

        assertThat(read()).isEqualTo(ProviderWindows.EMPTY);
    }

    @Test
    void providersDoNotShareStatistics() {
        String other = "p-" + UUID.randomUUID();
        store.record(provider, true, 100);
        store.record(other, false, 900);

        var windows = store.read(List.of(provider, other));

        assertThat(windows.get(provider).recent()).isEqualTo(new ProviderStats(1, 0, 100));
        assertThat(windows.get(other).recent()).isEqualTo(new ProviderStats(0, 1, 900));
    }

    @Test
    void aProviderWithNoTrafficReadsAsEmpty() {
        assertThat(read()).isEqualTo(ProviderWindows.EMPTY);
    }

    @Test
    void bucketsExpireOnTheirOwn() {
        store.record(provider, true, 100);
        long bucket = clock.instant().getEpochSecond() / 10; // the store's bucket size

        Long ttlSeconds = TEMPLATE.getExpire("routing:stats:" + provider + ":" + bucket);

        assertThat(ttlSeconds).isNotNull().isPositive().isLessThanOrEqualTo(600);
    }

    @Test
    void failsLoudlyWhenRedisIsUnreachable() {
        // Port 1 refuses connections. The caller, not the store, decides to fail open.
        RedisProviderStatsStore unreachable = new RedisProviderStatsStore(templateFor("localhost", 1), clock);

        assertThatThrownBy(() -> unreachable.read(List.of(provider))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> unreachable.record(provider, true, 100)).isInstanceOf(RuntimeException.class);
    }
}