package ae.bcbpsolutions.platform.augmenter.extend;

import java.util.Date;
import java.util.Map;
import java.util.Set;

/** What the shape check learned from the B-T input: T and the two chains. Small data only; no document bytes. */
public record Shape(Date signatureTime, Set<String> signerIds, Set<String> tsaIds, Set<String> leafIds,
        Map<ae.bcbpsolutions.platform.augmenter.dss.CertKey, String> chainByCert, Map<String, String> certInfo) {

    /** "signer" when the id belongs to the signature's own chain, otherwise "tsa" (LLD 8.2). */
    public String chainOf(final String id) {
        return signerIds.contains(id) ? "signer" : "tsa";
    }

    public String info(final String id) {
        return id == null ? null : certInfo.get(id);
    }
}
