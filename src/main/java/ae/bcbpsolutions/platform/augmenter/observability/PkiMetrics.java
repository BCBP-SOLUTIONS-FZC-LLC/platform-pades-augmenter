package ae.bcbpsolutions.platform.augmenter.observability;

import ae.bcbpsolutions.platform.augmenter.dss.RequestContext;
import ae.bcbpsolutions.platform.augmenter.pki.CrlCache;
import ae.bcbpsolutions.platform.augmenter.pki.PkiObserver;
import ae.bcbpsolutions.platform.augmenter.pki.PkiReason;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;

/** PKI call latency (platform_dependency_request_seconds) and the request's failure reasons. */
public final class PkiMetrics implements PkiObserver {
    private final MeterRegistry registry;

    public PkiMetrics(final MeterRegistry registry) {
        this.registry = registry;
    }

    public void watch(final CrlCache cache) {
        Gauge.builder("platform.pades.augment.crl.cache.entries", cache, CrlCache::size).register(registry);
    }

    @Override
    public void call(final String dependency, final String operation, final String outcome, final long nanos) {
        Timer.builder("platform.dependency.request").tag("dependency", dependency).tag("operation", operation)
                .tag("outcome", outcome).publishPercentileHistogram().maximumExpectedValue(Duration.ofSeconds(10))
                .register(registry).record(Duration.ofNanos(nanos));
    }

    @Override
    public void failure(final PkiReason reason) {
        RequestContext c = RequestContext.current();
        if (c != null) {
            c.pkiReason(reason.label());
        }
    }
}
