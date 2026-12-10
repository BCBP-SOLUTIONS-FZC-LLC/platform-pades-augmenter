package ae.bcbpsolutions.platform.augmenter.observability;

import ae.bcbpsolutions.platform.augmenter.limits.ConcurrencyGate;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;

/** LLD 12.2 meters. Names export as platform_pades_augment_requests_total and so on. Buckets are aligned in Phase 4. */
public final class AugmentMetrics {
    private final MeterRegistry registry;

    public AugmentMetrics(final MeterRegistry registry, final ConcurrencyGate gate) {
        this.registry = registry;
        Gauge.builder("platform.pades.augment.inflight", gate, ConcurrencyGate::inflight).register(registry);
    }

    public void request(final boolean ok, final String code, final String reason, final long nanos) {
        String outcome = ok ? "ok" : "error";
        Counter.builder("platform.pades.augment.requests").tag("outcome", outcome).tag("code", code == null ? "" : code)
                .tag("reason", reason == null ? "" : reason).register(registry).increment();
        Timer.builder("platform.pades.augment.duration").tag("outcome", outcome).publishPercentileHistogram()
                .maximumExpectedValue(Duration.ofSeconds(10)).register(registry).record(Duration.ofNanos(nanos));
    }
}
