package ae.bcbpsolutions.platform.augmenter.api;

import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.stereotype.Component;

/**
 * The Prometheus scrape, served at {@code /metrics} on the management port (LLD 4.3, 12.2).
 *
 * <p>It is the registry's own text with one change: Micrometer's {@code *_max} gauges are dropped. They are not in the Observability
 * Standard's registry and {@code metricslint} refuses them; the histograms carry the same information.
 */
@Component
@Endpoint(id = "scrape")
public class ScrapeEndpoint {
    private final ObjectProvider<PrometheusMeterRegistry> registry;

    public ScrapeEndpoint(final ObjectProvider<PrometheusMeterRegistry> registry) {
        this.registry = registry;
    }

    @ReadOperation(produces = "text/plain;version=0.0.4;charset=utf-8")
    public String scrape() {
        PrometheusMeterRegistry r = registry.getIfAvailable();
        return r == null ? "" : withoutMax(r.scrape());
    }

    public static String withoutMax(final String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (String line : text.split("\n", -1)) {
            if (!line.isEmpty() && !name(line).endsWith("_max")) {
                out.append(line).append('\n');
            }
        }
        return out.toString();
    }

    private static String name(final String line) {
        String s = line.startsWith("# HELP ") || line.startsWith("# TYPE ") ? line.substring(7) : line;
        int end = s.length();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '{' || c == ' ') {
                end = i;
                break;
            }
        }
        return s.substring(0, end);
    }
}
