package spike;

import eu.europa.esig.dss.enumerations.CertificateStatus;
import eu.europa.esig.dss.model.x509.CertificateToken;
import eu.europa.esig.dss.spi.x509.revocation.crl.CRLSource;
import eu.europa.esig.dss.spi.x509.revocation.crl.CRLToken;
import eu.europa.esig.dss.spi.x509.revocation.ocsp.OCSPSource;
import eu.europa.esig.dss.spi.x509.revocation.ocsp.OCSPToken;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Request-scoped recording of every revocation token EU DSS obtains (AUG-OQ-8 candidate mechanism). The 6.5.1
 * alerts report revoked only for the signature's own chain and say nothing about OCSP freshness for leaves
 * once the Root-CRL warning has to be silenced, so the service enforces LLD 7.1 itself from these records.
 */
final class Recorder {
    record Rec(String kind, String certId, CertificateStatus status, Date produced, Date thisUpdate, Date nextUpdate, String url) {
        @Override public String toString() {
            return kind + " " + certId.substring(0, 8) + " " + status + " produced=" + (produced == null ? "-" : produced.toInstant())
                    + " this=" + (thisUpdate == null ? "-" : thisUpdate.toInstant());
        }
    }

    final List<Rec> recs = new CopyOnWriteArrayList<>();
    /** Serials listed as revoked in any CRL DSS obtained: DSS evaluates a shared CRL for one certificate only. */
    final java.util.Set<java.math.BigInteger> crlRevoked = java.util.concurrent.ConcurrentHashMap.newKeySet();

    OCSPSource wrap(OCSPSource d) {
        return new OCSPSource() {
            @Override public OCSPToken getRevocationToken(CertificateToken c, CertificateToken i) {
                OCSPToken t = d.getRevocationToken(c, i);
                if (t != null) {
                    recs.add(new Rec("OCSP", c.getDSSIdAsString(), t.getStatus(), t.getProductionDate(), t.getThisUpdate(), t.getNextUpdate(), t.getSourceURL()));
                }
                return t;
            }
        };
    }

    CRLSource wrap(CRLSource d) {
        return new CRLSource() {
            @Override public CRLToken getRevocationToken(CertificateToken c, CertificateToken i) {
                CRLToken t = d.getRevocationToken(c, i);
                if (t != null) {
                    recs.add(new Rec("CRL", c.getDSSIdAsString(), t.getStatus(), t.getProductionDate(), t.getThisUpdate(), t.getNextUpdate(), t.getSourceURL()));
                    try {
                        var h = new org.bouncycastle.cert.X509CRLHolder(t.getEncoded());
                        for (Object e : h.getRevokedCertificates()) {
                            crlRevoked.add(((org.bouncycastle.cert.X509CRLEntryHolder) e).getSerialNumber());
                        }
                    } catch (Exception ex) { throw new IllegalStateException(ex); }
                }
                return t;
            }
        };
    }

    /** Verdict per LLD 7.1 / 8.1. Returns null when the evidence is acceptable. */
    String verdict(Date t, java.util.Set<String> signerIds, java.util.Set<String> tsaIds,
            java.util.Map<java.math.BigInteger, String> chainBySerial) {
        for (var ser : crlRevoked) {
            String ch = chainBySerial.get(ser);
            if (ch != null) return "revoked(chain=" + ch + ", CRL lists serial " + ser + ")";
        }
        for (Rec r : recs) {
            if (r.status != CertificateStatus.GOOD) {
                String chain = signerIds.contains(r.certId) ? "signer" : tsaIds.contains(r.certId) ? "tsa" : "?";
                return "revoked(chain=" + chain + ", " + r.kind + " status=" + r.status + ")";
            }
        }
        for (Rec r : recs) {
            if (r.kind.equals("OCSP") && r.produced != null && r.produced.getTime() < t.getTime() - 60_000L) {
                return "evidence_unavailable(stale_evidence, producedAt=" + r.produced.toInstant() + " T=" + t.toInstant() + ")";
            }
        }
        return null;
    }
}
