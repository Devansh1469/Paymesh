package com.paymesh.payment.adapter.out.redis;

import com.paymesh.payment.domain.routing.ProviderStats;
import com.paymesh.payment.domain.routing.ProviderStatsStore;
import com.paymesh.payment.domain.routing.ProviderWindows;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Rolling statistics in Redis: one hash per provider per 10-second bucket, expiring on its own.
 * Writes are three hash increments in one pipeline. A read fetches every bucket of the longest
 * window for all providers in a single round trip, then sums the buckets in memory.
 */
@Component
class RedisProviderStatsStore implements ProviderStatsStore {

    private static final long BUCKET_SECONDS = 10;
    private static final int RECENT_BUCKETS = 6; // about one minute
    private static final int EXTENDED_BUCKETS = 30; // about five minutes
    // Comfortably longer than the longest window; older data is of no use to routing.
    private static final Duration RETENTION = Duration.ofMinutes(10);

    private static final String ANSWERED = "answered";
    private static final String UNAVAILABLE = "unavailable";
    private static final String LATENCY = "latency_ms";
    private static final List<String> FIELDS = List.of(ANSWERED, UNAVAILABLE, LATENCY);

    private final StringRedisTemplate redis;
    private final Clock clock;

    RedisProviderStatsStore(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    @Override
    public void record(String provider, boolean answered, long latencyMillis) {
        String key = key(provider, bucketOf(clock.instant().getEpochSecond()));
        String outcomeField = answered ? ANSWERED : UNAVAILABLE;
        long latency = Math.max(0, latencyMillis);

        redis.executePipelined(new SessionCallback<Object>() {
            @Override
            @SuppressWarnings("unchecked")
            public <K, V> Object execute(RedisOperations<K, V> operations) {
                RedisOperations<String, String> ops = (RedisOperations<String, String>) operations;
                ops.<String, String>opsForHash().increment(key, outcomeField, 1);
                ops.<String, String>opsForHash().increment(key, LATENCY, latency);
                ops.expire(key, RETENTION);
                return null; // results of a pipelined session are collected by the template
            }
        });
    }

    @Override
    public Map<String, ProviderWindows> read(Collection<String> providers) {
        List<String> names = List.copyOf(providers);
        long currentBucket = bucketOf(clock.instant().getEpochSecond());

        List<Object> replies = redis.executePipelined(new SessionCallback<Object>() {
            @Override
            @SuppressWarnings("unchecked")
            public <K, V> Object execute(RedisOperations<K, V> operations) {
                RedisOperations<String, String> ops = (RedisOperations<String, String>) operations;
                for (String provider : names) {
                    for (int back = 0; back < EXTENDED_BUCKETS; back++) {
                        ops.<String, String>opsForHash().multiGet(key(provider, currentBucket - back), FIELDS);
                    }
                }
                return null;
            }
        });

        // A short or garbled reply must not be read as "no traffic": that would score a sick provider as new.
        if (replies.size() != names.size() * EXTENDED_BUCKETS) {
            throw new IllegalStateException(
                    "expected %d replies from Redis but got %d".formatted(names.size() * EXTENDED_BUCKETS, replies.size()));
        }

        Map<String, ProviderWindows> result = new HashMap<>();
        int next = 0;
        for (String provider : names) {
            ProviderStats recent = ProviderStats.EMPTY;
            ProviderStats extended = ProviderStats.EMPTY;
            for (int back = 0; back < EXTENDED_BUCKETS; back++) {
                ProviderStats bucket = parse(replies.get(next++));
                extended = extended.plus(bucket);
                if (back < RECENT_BUCKETS) {
                    recent = recent.plus(bucket);
                }
            }
            result.put(provider, new ProviderWindows(recent, extended));
        }
        return result;
    }

    private static ProviderStats parse(Object reply) {
        if (!(reply instanceof List<?> values) || values.size() != FIELDS.size()) {
            throw new IllegalStateException("unexpected Redis reply: " + reply);
        }
        // A bucket nobody wrote to comes back as nulls, which is zero traffic.
        return new ProviderStats(number(values.get(0)), number(values.get(1)), number(values.get(2)));
    }

    private static long number(Object value) {
        return value == null ? 0 : Long.parseLong(value.toString());
    }

    private static long bucketOf(long epochSecond) {
        return epochSecond / BUCKET_SECONDS;
    }

    private static String key(String provider, long bucket) {
        return "routing:stats:" + provider + ":" + bucket;
    }
}