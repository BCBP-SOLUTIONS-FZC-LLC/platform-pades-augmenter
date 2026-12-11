package ae.bcbpsolutions.platform.augmenter.observability;

import java.time.Duration;
import java.util.Arrays;

/**
 * The Observability Standard's histogram bucket presets, copied from {@code platform-gincommon}'s
 * {@code internal/obsregistry/registry.json} ({@code bucket_presets}). The registry is the source of truth; a test compares
 * these to the pinned copy of that registry.
 */
public final class Buckets {
    /** Preset {@code request_duration}, seconds. */
    private static final double[] REQUEST_DURATION = {0.001, 0.002, 0.005, 0.01, 0.015, 0.025, 0.05, 0.075, 0.1, 0.15, 0.2, 0.3, 0.5,
        0.75, 1, 2, 5, 10};
    /** Preset {@code payload_size}, bytes. */
    private static final double[] PAYLOAD_SIZE = {128, 256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536, 262144, 1048576, 4194304,
        16777216};
    /** Preset {@code dependency_request}, seconds. */
    private static final double[] DEPENDENCY_REQUEST = {0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10, 30};

    public static double[] requestDuration() {
        return REQUEST_DURATION.clone();
    }

    public static double[] payloadSize() {
        return PAYLOAD_SIZE.clone();
    }

    public static double[] dependencyRequest() {
        return DEPENDENCY_REQUEST.clone();
    }

    private Buckets() {
    }

    public static Duration[] durations(final double[] seconds) {
        return Arrays.stream(seconds).mapToObj(s -> Duration.ofNanos(Math.round(s * 1e9))).toArray(Duration[]::new);
    }
}
