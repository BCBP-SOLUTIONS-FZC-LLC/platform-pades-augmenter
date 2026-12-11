package ae.bcbpsolutions.platform.augmenter.config;

import ae.bcbpsolutions.platform.augmenter.AugmenterApplication;
import ae.bcbpsolutions.platform.augmenter.dss.DssExtender;
import ae.bcbpsolutions.platform.augmenter.dss.DssServiceFactory;
import ae.bcbpsolutions.platform.augmenter.extend.ExtendService;
import ae.bcbpsolutions.platform.augmenter.extend.ShapeChecker;
import ae.bcbpsolutions.platform.augmenter.limits.ConcurrencyGate;
import ae.bcbpsolutions.platform.augmenter.limits.ReadinessGate;
import ae.bcbpsolutions.platform.augmenter.observability.AugmentMetrics;
import ae.bcbpsolutions.platform.augmenter.observability.HttpMetricsFilter;
import ae.bcbpsolutions.platform.augmenter.observability.PkiMetrics;
import ae.bcbpsolutions.platform.augmenter.pki.AllowlistDataLoader;
import ae.bcbpsolutions.platform.augmenter.pki.CrlCache;
import ae.bcbpsolutions.platform.augmenter.pki.PkiHttp;
import eu.europa.esig.dss.pades.signature.PAdESService;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import java.util.List;
import java.util.concurrent.ExecutorService;
import org.springframework.boot.micrometer.metrics.autoconfigure.MeterRegistryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Wires the service. Settings are validated here, so a bad configuration stops the pod before readiness (LLD 13). */
@Configuration
public class AugmenterConfiguration {

    @Bean
    Settings settings(final Environment env) {
        return SettingsLoader.load(env::getProperty);
    }

    /** Identity on every metric (LLD 12.1). */
    @Bean
    MeterRegistryCustomizer<MeterRegistry> identityTags(final Settings s) {
        return r -> r.config().commonTags(List.of(Tag.of("domain", s.domain()), Tag.of("service", s.service()),
                Tag.of("environment", s.environment())));
    }

    /** platform_build_info{version} = 1, and the HTTP server metric of the Standard (LLD 12.2). */
    @Bean
    HttpMetricsFilter httpMetricsFilter(final MeterRegistry registry) {
        String v = AugmenterApplication.class.getPackage().getImplementationVersion();
        Gauge.builder("platform.build.info", () -> 1).tag("version", v == null ? "dev" : v).register(registry);
        return new HttpMetricsFilter(registry);
    }

    @Bean
    ConcurrencyGate concurrencyGate(final Settings s, final ReadinessGate readiness) {
        ConcurrencyGate g = new ConcurrencyGate(s.maxConcurrent(), s.queueWait());
        readiness.attach(g);
        return g;
    }

    @Bean
    PkiMetrics pkiMetrics(final MeterRegistry registry) {
        return new PkiMetrics(registry);
    }

    @Bean
    AllowlistDataLoader pkiLoader(final Settings s, final PkiMetrics metrics) {
        CrlCache cache = new CrlCache(s.crlCacheEntries(), System::currentTimeMillis, metrics);
        metrics.watch(cache);
        return new AllowlistDataLoader(s.pkiUrlPrefixes(), PkiHttp.client(s.pkiCaFile(), s.httpProxy()), s.pkiTimeout(),
                s.maxCrlBytes(), cache, metrics);
    }

    @Bean
    PAdESService padesService(final Settings s, final AllowlistDataLoader loader) {
        return DssServiceFactory.create(s, loader);
    }

    @Bean(destroyMethod = "shutdownNow")
    ExecutorService extendExecutor(final Settings s) {
        // Bounded, no queue: an abandoned worker (EU DSS and PDFBox can ignore an interrupt) keeps its thread, so zombies count
        // against the same limit as live requests and can never pile up. A task that finds no free thread is refused as busy.
        return new java.util.concurrent.ThreadPoolExecutor(s.maxConcurrent(), s.maxConcurrent(), 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
                new java.util.concurrent.SynchronousQueue<>(), r -> {
                    Thread t = new Thread(r, "extend-worker");
                    t.setDaemon(true);
                    return t;
                });
    }

    @Bean
    ExtendService extendService(final Settings s, final PAdESService service, final ExecutorService extendExecutor) {
        return new ExtendService(new ShapeChecker(PemFiles.certificates("AUGMENTER_TRUST_ROOTS_FILE", s.trustRootsFile()),
                PemFiles.certificates("AUGMENTER_TRUST_INTERMEDIATES_FILE", s.trustIntermediatesFile())), new DssExtender(service), extendExecutor, s.requestDeadline(),
                s.maxCrlBytes() + 1024L * 1024L);
    }

    @Bean
    AugmentMetrics augmentMetrics(final MeterRegistry registry, final ConcurrencyGate gate) {
        return new AugmentMetrics(registry, gate);
    }
}
