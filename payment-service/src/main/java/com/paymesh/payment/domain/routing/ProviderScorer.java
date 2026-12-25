package com.paymesh.payment.domain.routing;

/**
 * Turns a provider's recent behaviour into a weight in (0, 1]. Higher means "send it more traffic".
 *
 * <pre>
 * score = availability^exponent / (1 + averageLatency / latencyReference)     (never below minScore)
 * </pre>
 *
 * The exponent is high so that a provider failing half its calls is starved quickly. The floor
 * keeps a trickle of probe traffic flowing, which is how a recovered provider gets noticed.
 */
public final class ProviderScorer {

    /**
     * Score of a provider with no usable history. It is the highest possible score on purpose:
     * an unmeasured provider is tried (optimistic initialisation), so it can start earning data.
     */
    static final double NO_DATA_SCORE = 1.0;

    private final ScoringPolicy policy;

    public ProviderScorer(ScoringPolicy policy) {
        this.policy = policy;
    }

    public double score(ProviderWindows windows) {
        ProviderStats basis = basisOf(windows);
        if (basis == null) {
            return NO_DATA_SCORE;
        }
        double availability = Math.pow(basis.availability(), policy.availabilityExponent());
        double speed = 1.0 / (1.0 + basis.averageLatencyMillis() / policy.latencyReferenceMillis());
        return Math.max(policy.minScore(), availability * speed);
    }

    /**
     * The recent window reacts fastest, so it wins when it has enough calls to mean something.
     * Otherwise the longer window is used, and with neither there is no basis for a judgement
     * (one unlucky call must not blacklist a provider).
     */
    private ProviderStats basisOf(ProviderWindows windows) {
        if (windows.recent().calls() >= policy.minSamples()) {
            return windows.recent();
        }
        if (windows.extended().calls() >= policy.minSamples()) {
            return windows.extended();
        }
        return null;
    }
}