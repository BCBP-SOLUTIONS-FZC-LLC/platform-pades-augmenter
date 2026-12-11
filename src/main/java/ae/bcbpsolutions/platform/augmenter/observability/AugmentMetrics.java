package ae.bcbpsolutions.platform.augmenter.observability;

import ae.bcbpsolutions.platform.augmenter.limits.ConcurrencyGate;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;

/** LLD 12.2 meters. Names export as platform_pades_augment_requests_total and so on. Histogram buckets are the Standard's. */
public final class AugmentMetrics {
    private final MeterRegistry registry;

    public AugmentMetrics(final MeterRegistry registry, final ConcurrencyGate gate) {
        this.registry = registry;
        Gauge.builder("platform.pades.augment.inflight", gate, ConcurrencyGate::inflight).register(registry);
    }

    /**
     * The Standard's outcome vocabulary: success; failure (rejected for a business reason: a revoked certificate or a bad
     * document); error (a system or transport fault).
     */
    public static String outcome(final boolean ok, final String code) {
        if (ok) {
            return "success";
        }
        return "revoked".equals(code) || "bad_input".equals(code) ? "failure" : "error";
    }

    public void request(final boolean ok, final String code, final String reason, final long nanos) {
        String outcome = outcome(ok, code);
        Counter.builder("platform.pades.augment.requests").tag("outcome", outcome).tag("code", code == null ? "none" : code)
                .tag("reason", reason == null ? "none" : reason).register(registry).increment();
        Timer.builder("platform.pades.augment.duration").tag("outcome", outcome).serviceLevelObjectives(Buckets.durations(Buckets.requestDuration()))
                .register(registry).record(Duration.ofNanos(nanos));
    }
}
