package ae.bcbpsolutions.platform.augmenter.api;

import ae.bcbpsolutions.platform.augmenter.extend.ExtendException;
import ae.bcbpsolutions.platform.augmenter.extend.ExtendService;
import ae.bcbpsolutions.platform.augmenter.limits.BodyReader;
import ae.bcbpsolutions.platform.augmenter.limits.ConcurrencyGate;
import ae.bcbpsolutions.platform.augmenter.observability.AugmentMetrics;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Locale;
import java.util.UUID;
import ae.bcbpsolutions.platform.augmenter.config.Settings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import static net.logstash.logback.argument.StructuredArguments.kv;

/**
 * POST /v1/extend (LLD 4.1). Logs only the fields of LLD 11 item 5: request id, outcome, code, reason, sizes,
 * duration and, for revoked, the affected certificate's serial and issuer. Never a body, never an exception message.
 */
@RestController
public class ExtendController {
    private static final Logger LOG = LoggerFactory.getLogger(ExtendController.class);

    private final ExtendService service;
    private final ConcurrencyGate gate;
    private final AugmentMetrics metrics;
    private final long maxPdfBytes;
    private final java.time.Duration readDeadline;

    @Autowired
    public ExtendController(final ExtendService service, final ConcurrencyGate gate, final AugmentMetrics metrics,
            final Settings settings) {
        this(service, gate, metrics, settings.maxPdfBytes(), settings.requestDeadline());
    }

    public ExtendController(final ExtendService service, final ConcurrencyGate gate, final AugmentMetrics metrics,
            final long maxPdfBytes) {
        this(service, gate, metrics, maxPdfBytes, java.time.Duration.ofSeconds(2));
    }

    public ExtendController(final ExtendService service, final ConcurrencyGate gate, final AugmentMetrics metrics,
            final long maxPdfBytes, final java.time.Duration readDeadline) {
        this.readDeadline = readDeadline;
        this.service = service;
        this.gate = gate;
        this.metrics = metrics;
        this.maxPdfBytes = maxPdfBytes;
    }

    @PostMapping("/v1/extend")
    public ResponseEntity<?> extend(final HttpServletRequest req) {
        long t0 = System.nanoTime();
        String id = UUID.randomUUID().toString();
        long inBytes = -1;
        try {
            // 1. Admit
            String ct = req.getContentType();
            if (!isPdf(ct)) {
                throw ExtendException.badInput("bad_pdf", "Content-Type must be application/pdf");
            }
            long declared = req.getContentLengthLong();
            if (declared > maxPdfBytes) {
                throw ExtendException.tooLarge();
            }
            try (ConcurrencyGate.Permit permit = gate.tryAcquire()) {
                if (permit == null) {
                    throw ExtendException.unavailable("busy", 503, "no capacity is available", null);
                }
                // 2. Read
                byte[] in;
                try {
                    in = BodyReader.read(req.getInputStream(), maxPdfBytes, declared, t0 + readDeadline.toNanos());
                } catch (IOException e) {
                    // A slow sender or a client that went away is the client's problem, not a service error.
                    throw ExtendException.badInput("bad_pdf", "the request body could not be read in time");
                }
                if (in == null) {
                    throw ExtendException.tooLarge();
                }
                inBytes = in.length;
                // 3 to 8
                byte[] out = service.extend(in, readDeadline.minusNanos(System.nanoTime() - t0));
                // 9. Answer
                done(id, true, null, null, inBytes, out.length, t0, null);
                return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).contentLength(out.length).body(out);
            }
        } catch (ExtendException e) {
            done(id, false, e.code().wire(), e.reason(), inBytes, -1, t0, e);
            return ResponseEntity.status(e.status()).contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorBody(e.code().wire(), e.chain(), e.getMessage()));
        } catch (RuntimeException | StackOverflowError | OutOfMemoryError e) {
            if (e instanceof OutOfMemoryError) {
                throw (OutOfMemoryError) e; // -XX:+ExitOnOutOfMemoryError
            }
            ExtendException x = ExtendException.unavailable("internal", 500, "unexpected failure", null);
            LOG.error("extend failed", kv("request_id", id), kv("error_class", e.getClass().getName()));
            done(id, false, x.code().wire(), x.reason(), inBytes, -1, t0, x);
            return ResponseEntity.status(500).contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorBody(x.code().wire(), null, x.getMessage()));
        }
    }

    private static boolean isPdf(final String contentType) {
        if (contentType == null) {
            return false;
        }
        try {
            MediaType m = MediaType.parseMediaType(contentType);
            return "application".equals(m.getType().toLowerCase(Locale.ROOT)) && "pdf".equals(m.getSubtype().toLowerCase(Locale.ROOT));
        } catch (org.springframework.http.InvalidMediaTypeException e) {
            return false;
        }
    }

    private void done(final String id, final boolean ok, final String code, final String reason, final long in, final long out,
            final long t0, final ExtendException e) {
        long nanos = System.nanoTime() - t0;
        metrics.request(ok, code, reason, nanos);
        String cert = e == null ? null : e.certInfo();
        if (ok) {
            LOG.info("extend", kv("request_id", id), kv("outcome", AugmentMetrics.outcome(true, null)), kv("input_bytes", in), kv("output_bytes", out),
                    kv("duration_ms", nanos / 1_000_000));
        } else if (cert != null) {
            LOG.warn("extend", kv("request_id", id), kv("outcome", AugmentMetrics.outcome(false, code)), kv("code", code), kv("reason", reason),
                    kv("input_bytes", in), kv("duration_ms", nanos / 1_000_000), kv("certificate", cert));
        } else {
            boolean defect = "self_check_failed".equals(reason);
            if (defect) {
                LOG.error("extend", kv("request_id", id), kv("outcome", AugmentMetrics.outcome(false, code)), kv("code", code), kv("reason", reason),
                        kv("input_bytes", in), kv("duration_ms", nanos / 1_000_000));
            } else {
                LOG.warn("extend", kv("request_id", id), kv("outcome", AugmentMetrics.outcome(false, code)), kv("code", code), kv("reason", reason),
                        kv("input_bytes", in), kv("duration_ms", nanos / 1_000_000));
            }
        }
    }
}
