package ae.bcbpsolutions.platform.augmenter.dss;

import static org.assertj.core.api.Assertions.assertThat;

import eu.europa.esig.dss.enumerations.CertificateStatus;
import java.util.Date;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** LLD 7.1: an end-entity certificate is evidenced by OCSP, never by a CRL. */
class EvidenceRecorderLeafTest {
    @Test
    void aLeafCoveredOnlyByACrlIsABreach() {
        EvidenceRecorder r = new EvidenceRecorder();
        r.record(new EvidenceRecorder.Rec("CRL", "leaf", CertificateStatus.GOOD, new Date()));
        EvidenceRecorder.Verdict v = r.leafEvidenceBreach(Set.of("leaf"));
        assertThat(v).isNotNull();
        assertThat(v.kind()).isEqualTo(EvidenceRecorder.Kind.NO_LEAF_OCSP);
        assertThat(v.certId()).isEqualTo("leaf");
    }

    @Test
    void aLeafWithNoEvidenceAtAllIsABreach() {
        assertThat(new EvidenceRecorder().leafEvidenceBreach(Set.of("leaf"))).isNotNull();
    }

    @Test
    void ocspForEveryLeafIsAccepted() {
        EvidenceRecorder r = new EvidenceRecorder();
        r.record(new EvidenceRecorder.Rec("OCSP", "a", CertificateStatus.GOOD, new Date()));
        r.record(new EvidenceRecorder.Rec("OCSP", "b", CertificateStatus.GOOD, new Date()));
        r.record(new EvidenceRecorder.Rec("CRL", "intermediate", CertificateStatus.GOOD, new Date()));
        assertThat(r.leafEvidenceBreach(Set.of("a", "b"))).isNull();
    }
}
