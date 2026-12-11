package ae.bcbpsolutions.platform.augmenter.api;

import ae.bcbpsolutions.platform.augmenter.limits.ReadinessGate;
import java.util.Map;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.web.WebEndpointResponse;
import org.springframework.stereotype.Component;

/** /healthz and /readyz on the management port (LLD 4.3). Neither calls the PKI. */
public final class ManagementEndpoints {
    private ManagementEndpoints() {
    }

    /** Liveness: the JVM answers. */
    @Component
    @Endpoint(id = "healthz")
    public static final class Healthz {
        @ReadOperation
        public Map<String, String> live() {
            return Map.of("status", "UP");
        }
    }

    /** Readiness: configuration valid and DSS service built (the beans exist), and not shutting down. */
    @Component
    @Endpoint(id = "readyz")
    public static final class Readyz {
        private final ReadinessGate gate;

        public Readyz(final ReadinessGate gate) {
            this.gate = gate;
        }

        @ReadOperation
        public WebEndpointResponse<Map<String, String>> ready() {
            return gate.ready() ? new WebEndpointResponse<>(Map.of("status", "UP"), 200)
                    : new WebEndpointResponse<>(Map.of("status", "DOWN"), 503);
        }
    }
}
