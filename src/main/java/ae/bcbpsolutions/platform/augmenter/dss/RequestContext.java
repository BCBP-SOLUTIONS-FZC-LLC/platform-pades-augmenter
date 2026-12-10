package ae.bcbpsolutions.platform.augmenter.dss;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Request-scoped state for one extension (AUG-R-1 finding 2): the revocation tokens EU DSS obtained, the alerts it
 * raised and the PKI failure reasons. Bound to the worker thread; the shared PAdES service and sources find it here.
 * Holds identifiers and statuses only, never document bytes.
 */
public final class RequestContext implements AutoCloseable {
    private static final ThreadLocal<RequestContext> CURRENT = new ThreadLocal<>();

    /** The alert kinds this service configures to throw. */
    public enum AlertKind { REVOKED, MISSING, INVALID_TIMESTAMP }

    /** An alert EU DSS raised, with the DSS certificate or timestamp ids it named. */
    public record AlertRecord(AlertKind kind, List<String> ids) {
    }

    private final EvidenceRecorder recorder = new EvidenceRecorder();
    private final List<String> pkiReasons = new CopyOnWriteArrayList<>();
    private final List<AlertRecord> alerts = new CopyOnWriteArrayList<>();

    private RequestContext() {
    }

    public static RequestContext open() {
        RequestContext c = new RequestContext();
        CURRENT.set(c);
        return c;
    }

    /** The context of the calling thread, or null outside a request (for example the shape check). */
    public static RequestContext current() {
        return CURRENT.get();
    }

    public EvidenceRecorder recorder() {
        return recorder;
    }

    public void pkiReason(final String reason) {
        pkiReasons.add(reason);
    }

    public String firstPkiReason() {
        return pkiReasons.isEmpty() ? null : pkiReasons.get(0);
    }

    public void alert(final AlertRecord a) {
        alerts.add(a);
    }

    public List<AlertRecord> alerts() {
        return alerts;
    }

    @Override
    public void close() {
        CURRENT.remove();
    }
}
