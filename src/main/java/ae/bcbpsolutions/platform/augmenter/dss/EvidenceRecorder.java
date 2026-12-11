package ae.bcbpsolutions.platform.augmenter.dss;

import eu.europa.esig.dss.enumerations.CertificateStatus;
import java.math.BigInteger;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * Records every revocation token EU DSS obtains for one request and decides LLD 7.1 from them. EU DSS 6.5.1 alerts
 * do not report a revoked TSA leaf, do not enforce OCSP freshness once the Root-CRL warning is silenced, and report a
 * revoked intermediate only as "missing" for the leaf (AUG-R-1 findings 2 and 8.2), so the service decides itself.
 */
public final class EvidenceRecorder {
    /** OCSP tolerance: platform-sealing rev 1.9 accepts producedAt at or after T minus 60 s (delta #23). */
    public static final long FRESHNESS_TOLERANCE_MILLIS = 60_000L;

    /** One token. */
    public record Rec(String kind, String certId, CertificateStatus status, Date produced) {
    }

    /** What the evidence says. */
    public enum Kind { REVOKED, STALE, NO_LEAF_OCSP }

    /** A policy breach found in the evidence. chain is "signer" or "tsa" for REVOKED, and certId names the certificate. */
    public record Verdict(Kind kind, String chain, String certId) {
    }

    private final List<Rec> recs = new CopyOnWriteArrayList<>();
    private final Set<BigInteger> crlRevoked = ConcurrentHashMap.newKeySet();

    public void record(final Rec r) {
        recs.add(r);
    }

    public void crlRevokedSerial(final BigInteger serial) {
        crlRevoked.add(serial);
    }

    public List<Rec> records() {
        return recs;
    }

    /**
     * LLD 7.1: an end-entity certificate is evidenced by OCSP, never by a CRL. DSS gives both sources, so a leaf whose OCSP
     * failed could be covered by a CRL that the freshness test does not see. Call it on the success path only: during a
     * failure the records are incomplete by nature.
     *
     * @return a NO_LEAF_OCSP verdict naming the first leaf without an OCSP token, or null
     */
    public Verdict leafEvidenceBreach(final Set<String> leafIds) {
        for (String leaf : leafIds) {
            boolean ocsp = false;
            for (Rec r : recs) {
                if ("OCSP".equals(r.kind()) && leaf.equals(r.certId())) {
                    ocsp = true;
                    break;
                }
            }
            if (!ocsp) {
                return new Verdict(Kind.NO_LEAF_OCSP, null, leaf);
            }
        }
        return null;
    }

    /**
     * Returns the first breach, or null when the evidence is acceptable.
     *
     * @param t            signature time (the timestamp's genTime)
     * @param chainOf      maps a DSS certificate id to "signer" or "tsa"
     * @param chainBySerial chain of each certificate of the document, by serial, for CRL entries
     * @param leafIds      DSS ids of the two end-entity certificates (OCSP freshness applies to them)
     */
    public Verdict verdict(final Date t, final Function<String, String> chainOf, final Map<BigInteger, String> chainBySerial,
            final Set<String> leafIds) {
        for (BigInteger serial : crlRevoked) {
            String chain = chainBySerial.get(serial);
            if (chain != null) {
                return new Verdict(Kind.REVOKED, chain, null);
            }
        }
        for (Rec r : recs) {
            if (r.status() != CertificateStatus.GOOD) {
                return new Verdict(Kind.REVOKED, chainOf.apply(r.certId()), r.certId());
            }
        }
        for (Rec r : recs) {
            if ("OCSP".equals(r.kind()) && leafIds.contains(r.certId()) && r.produced() != null
                    && r.produced().getTime() < t.getTime() - FRESHNESS_TOLERANCE_MILLIS) {
                return new Verdict(Kind.STALE, null, r.certId());
            }
        }
        return null;
    }
}
