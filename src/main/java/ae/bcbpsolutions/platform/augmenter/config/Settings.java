package ae.bcbpsolutions.platform.augmenter.config;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** Typed configuration of LLD 13. Built and validated once at startup by {@link SettingsLoader}. */
public record Settings(
        String domain,
        String service,
        String environment,
        int port,
        int managementPort,
        Path trustRootsFile,
        Path trustIntermediatesFile,
        List<String> pkiUrlPrefixes,
        Path pkiCaFile,
        Duration pkiTimeout,
        long maxPdfBytes,
        long maxCrlBytes,
        int crlCacheEntries,
        int maxConcurrent,
        Duration queueWait,
        Duration requestDeadline,
        String httpProxy) {

    /** Caller's per-call budget (platform-sealing AUGMENTER_TIMEOUT); the server deadline must be below it. */
    public static final Duration CALLER_BUDGET = Duration.ofSeconds(3);
}
