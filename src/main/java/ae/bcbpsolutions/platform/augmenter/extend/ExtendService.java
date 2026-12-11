package ae.bcbpsolutions.platform.augmenter.extend;

import ae.bcbpsolutions.platform.augmenter.dss.EvidenceRecorder;
import ae.bcbpsolutions.platform.augmenter.dss.Extender;
import ae.bcbpsolutions.platform.augmenter.dss.RequestContext;
import ae.bcbpsolutions.platform.augmenter.limits.RequestBudget;
import ae.bcbpsolutions.platform.augmenter.observability.Spans;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** LLD 5 steps 3 to 8 for one B-T PDF, with a server-side deadline that abandons the work (LLD 4.1, 5). */
public final class ExtendService {
    private final ShapeChecker shapeChecker;
    private final Extender extender;
    private final ExecutorService executor;
    private final Duration deadline;
    private final long maxGrowth;

    public ExtendService(final ShapeChecker shapeChecker, final Extender extender, final ExecutorService executor,
            final Duration deadline) {
        this(shapeChecker, extender, executor, deadline, SelfCheck.MAX_GROWTH);
    }

    /** @param maxGrowth the self-check's cap on what the update may add */
    public ExtendService(final ShapeChecker shapeChecker, final Extender extender, final ExecutorService executor,
            final Duration deadline, final long maxGrowth) {
        this.maxGrowth = maxGrowth;
        this.shapeChecker = shapeChecker;
        this.extender = extender;
        this.executor = executor;
        this.deadline = deadline;
    }

    /** Runs the extension on a worker; on deadline the worker is interrupted and the call fails with unavailable. */
    public byte[] extend(final byte[] pdf) {
        return extend(pdf, deadline);
    }

    /**
     * As {@link #extend(byte[])}, within {@code budget} when that is shorter than the deadline: the caller's 3 s covers the
     * queue wait and the upload too, so the controller passes what is left of the request deadline.
     */
    public byte[] extend(final byte[] pdf, final Duration budget) {
        Duration limit = budget.compareTo(deadline) < 0 ? budget : deadline;
        if (limit.isNegative() || limit.isZero()) {
            throw ExtendException.unavailable("internal", 503, "the request deadline passed", null);
        }
        // The agent owns the server span's name ("POST /*"); augmenter.extend is its child and carries the outcome.
        Span span = Spans.start(Spans.EXTEND);
        try (Scope ignored = span.makeCurrent()) {
            byte[] out = run(pdf, limit);
            Spans.result(span, true, null, null);
            Spans.sizes(span, pdf.length, out.length);
            return out;
        } catch (ExtendException e) {
            Spans.result(span, false, e.code().wire(), e.reason());
            Spans.sizes(span, pdf.length, -1);
            throw e;
        } finally {
            span.end();
        }
    }

    private byte[] run(final byte[] pdf, final Duration limit) {
        Future<byte[]> f;
        try {
            f = executor.submit(Context.current().wrap(() -> extendNow(pdf, limit)));
        } catch (java.util.concurrent.RejectedExecutionException e) {
            throw ExtendException.unavailable("busy", 503, "no capacity is available", null);
        }
        try {
            return f.get(Math.max(1, limit.toMillis()), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            f.cancel(true);
            throw ExtendException.unavailable("internal", 503, "the request deadline passed", null);
        } catch (InterruptedException e) {
            f.cancel(true);
            Thread.currentThread().interrupt();
            throw ExtendException.unavailable("internal", 503, "the request was abandoned", null);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof ExtendException x) {
                throw x;
            }
            throw ExtendException.unavailable("internal", 500, "unexpected failure", null);
        }
    }

    /** The extension itself, on the calling thread, with no time budget. Package-visible for tests. */
    byte[] extendNow(final byte[] pdf) {
        return extendNow(pdf, null);
    }

    /** @param limit the time this extension may take; the PKI fetches share it (null: unlimited) */
    byte[] extendNow(final byte[] pdf, final Duration limit) {
        if (limit != null) {
            RequestBudget.start(limit);
        }
        try (RequestContext ctx = RequestContext.open()) {
            Shape shape = shapeChecker.check(pdf);
            byte[] out;
            try {
                out = extender.extend(pdf);
            } catch (Exception | StackOverflowError e) {
                throw mapFailure(ctx, shape, e);
            }
            EvidenceRecorder.Verdict v = verdict(ctx, shape);
            if (v != null) {
                throw fromVerdict(v, shape);
            }
            String breach = SelfCheck.verify(pdf, out, maxGrowth);
            if (breach != null) {
                throw ExtendException.unavailable("self_check_failed", 500, "output failed the self-check", null);
            }
            EvidenceRecorder.Verdict gap = ctx.recorder().leafEvidenceBreach(shape.leafIds());
            if (gap != null) {
                throw fromVerdict(gap, shape);
            }
            return out;
        } finally {
            RequestBudget.clear();
        }
    }

    private static EvidenceRecorder.Verdict verdict(final RequestContext ctx, final Shape shape) {
        return ctx.recorder().verdict(shape.signatureTime(), shape::chainOf, shape.chainByCert(), shape.leafIds());
    }

    private static ExtendException fromVerdict(final EvidenceRecorder.Verdict v, final Shape shape) {
        if (v.kind() == EvidenceRecorder.Kind.STALE || v.kind() == EvidenceRecorder.Kind.NO_LEAF_OCSP) {
            return ExtendException.evidence("stale_evidence", "revocation evidence is older than the signature time", null);
        }
        return ExtendException.revoked(v.chain(), shape.info(v.certId()));
    }

    /** Evidence first (a revoked intermediate arrives from EU DSS as "missing"), then the alert EU DSS raised. */
    private static ExtendException mapFailure(final RequestContext ctx, final Shape shape, final Throwable e) {
        EvidenceRecorder.Verdict v = verdict(ctx, shape);
        if (v != null) {
            return fromVerdict(v, shape);
        }
        List<RequestContext.AlertRecord> alerts = ctx.alerts();
        if (!alerts.isEmpty()) {
            RequestContext.AlertRecord a = alerts.get(0);
            switch (a.kind()) {
                case REVOKED:
                    String id = a.ids().isEmpty() ? null : a.ids().get(0);
                    return ExtendException.revoked(id == null ? "signer" : shape.chainOf(id), shape.info(id));
                case INVALID_TIMESTAMP:
                    return ExtendException.badInput("bad_pdf", "the signature timestamp is not valid");
                default:
                    String r = ctx.firstPkiReason();
                    return ExtendException.evidence(r == null ? "pki_invalid_response" : r, "revocation evidence is not available", null);
            }
        }
        String r = ctx.firstPkiReason();
        if (r != null) {
            return ExtendException.evidence(r, "revocation evidence is not available", null);
        }
        if (Thread.currentThread().isInterrupted() || e instanceof InterruptedException) {
            return ExtendException.unavailable("internal", 503, "the request was abandoned", null);
        }
        return ExtendException.unavailable("internal", 500, "unexpected failure", null);
    }
}
