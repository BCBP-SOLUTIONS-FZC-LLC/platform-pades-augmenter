package ae.bcbpsolutions.platform.augmenter.observability;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;

/**
 * The span names of LLD 12.5. Only the OpenTelemetry API is used: with the agent in the image the calls produce spans,
 * without it they do nothing. Attributes are limited to outcome, code, reason and sizes; never document content,
 * certificate content or URLs.
 */
public final class Spans {
    public static final String EXTEND = "augmenter.extend";
    public static final String OCSP = "augmenter.ocsp";
    public static final String CRL = "augmenter.crl";

    private static final Tracer TRACER = GlobalOpenTelemetry.getTracer("platform-pades-augmenter");

    private Spans() {
    }

    /** Starts a child span of the current context. The caller must {@link Span#end()} it. */
    public static Span start(final String name) {
        return TRACER.spanBuilder(name).setParent(Context.current()).startSpan();
    }

    public static void result(final Span span, final boolean ok, final String code, final String reason) {
        span.setAttribute(AttributeKey.stringKey("outcome"), AugmentMetrics.outcome(ok, code));
        span.setAttribute(AttributeKey.stringKey("code"), ok ? "none" : code);
        span.setAttribute(AttributeKey.stringKey("reason"), ok ? "none" : reason);
        if (!ok) {
            span.setStatus(StatusCode.ERROR);
        }
    }

    public static void sizes(final Span span, final long in, final long out) {
        span.setAttribute(AttributeKey.longKey("input.bytes"), in);
        if (out >= 0) {
            span.setAttribute(AttributeKey.longKey("output.bytes"), out);
        }
    }
}
