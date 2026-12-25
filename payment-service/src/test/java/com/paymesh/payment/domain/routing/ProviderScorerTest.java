package com.paymesh.payment.domain.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class ProviderScorerTest {

    private final ProviderScorer scorer = new ProviderScorer(new ScoringPolicy(10, 4, 500, 0.01));

    private static ProviderStats stats(long answered, long unavailable, long averageLatency) {
        return new ProviderStats(answered, unavailable, (answered + unavailable) * averageLatency);
    }

    private static ProviderWindows same(ProviderStats stats) {
        return new ProviderWindows(stats, stats);
    }

    @Test
    void aProviderWithNoHistoryGetsTheMaximumScore() {
        assertThat(scorer.score(ProviderWindows.EMPTY)).isEqualTo(1.0);
    }

    @Test
    void tooFewCallsIsNotEnoughToJudge() {
        // Seven calls in both windows, below the minimum of ten: one bad streak must not condemn it.
        assertThat(scorer.score(same(stats(0, 7, 100)))).isEqualTo(1.0);
    }

    @Test
    void aFasterProviderScoresHigher() {
        double fast = scorer.score(same(stats(100, 0, 100)));
        double slow = scorer.score(same(stats(100, 0, 400)));

        assertThat(fast).isCloseTo(0.8333, within(0.001)); // 1 / (1 + 100/500)
        assertThat(slow).isCloseTo(0.5555, within(0.001)); // 1 / (1 + 400/500)
        assertThat(fast).isGreaterThan(slow);
    }

    @Test
    void aProviderFailingMostCallsIsStarved() {
        assertThat(scorer.score(same(stats(40, 60, 100)))).isLessThan(0.05);
    }

    @Test
    void theScoreNeverDropsBelowTheFloor() {
        assertThat(scorer.score(same(stats(0, 100, 100)))).isEqualTo(0.01);
    }

    @Test
    void aDeclineIsNotAFailure() {
        // Declines are counted as answered, so a provider that only declines is a healthy provider.
        assertThat(scorer.score(same(stats(100, 0, 100)))).isCloseTo(0.8333, within(0.001));
    }

    @Test
    void theRecentWindowWinsWhenItHasEnoughCalls() {
        // Looked healthy for minutes, then collapsed in the last minute.
        ProviderWindows collapsing = new ProviderWindows(stats(2, 18, 100), stats(500, 20, 100));

        assertThat(scorer.score(collapsing)).isEqualTo(0.01);
    }

    @Test
    void theExtendedWindowIsUsedWhenRecentIsThin() {
        ProviderWindows quietNow = new ProviderWindows(stats(1, 1, 100), stats(100, 0, 100));

        assertThat(scorer.score(quietNow)).isCloseTo(0.8333, within(0.001));
    }

    @Test
    void rejectsAnInconsistentPolicy() {
        assertThatThrownBy(() -> new ScoringPolicy(0, 4, 500, 0.01)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScoringPolicy(10, 0, 500, 0.01)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScoringPolicy(10, 4, 500, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScoringPolicy(10, 4, 500, 1.5)).isInstanceOf(IllegalArgumentException.class);
    }
}