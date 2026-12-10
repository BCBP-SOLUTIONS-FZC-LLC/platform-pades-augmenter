package ae.bcbpsolutions.platform.augmenter.contract;

import static org.assertj.core.api.Assertions.assertThat;

import eu.europa.esig.dss.enumerations.SignatureLevel;
import eu.europa.esig.dss.model.InMemoryDocument;
import eu.europa.esig.dss.pades.validation.PDFDocumentValidator;
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier;
import eu.europa.esig.dss.spi.x509.CommonTrustedCertificateSource;
import eu.europa.esig.dss.model.x509.CertificateToken;
import eu.europa.esig.dss.spi.DSSUtils;
import eu.europa.esig.dss.simplereport.SimpleReport;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** LLD 15.3 interoperability: the output is read by the EU DSS validator as PAdES-B-LT, with no network (embedded evidence only). */
class EuDssValidatorInteropTest {
    private static final Path DATA = Path.of("src/test/resources/testdata");

    @Test
    void outputValidatesAsBaselineLtFromEmbeddedEvidence() throws Exception {
        Matcher m = Pattern.compile("-----BEGIN CERTIFICATE-----.*?-----END CERTIFICATE-----\n", Pattern.DOTALL)
                .matcher(Files.readString(DATA.resolve("eudss-pki.pem")));
        m.find();
        CertificateToken root = DSSUtils.loadCertificate(new ByteArrayInputStream(m.group().getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        CommonTrustedCertificateSource trusted = new CommonTrustedCertificateSource();
        trusted.addCertificate(root);
        CommonCertificateVerifier verifier = new CommonCertificateVerifier();
        verifier.setTrustedCertSources(trusted); // no online sources: the evidence must be in the document

        PDFDocumentValidator v = new PDFDocumentValidator(new InMemoryDocument(Files.readAllBytes(DATA.resolve("eudss-augmented.pdf"))));
        v.setCertificateVerifier(verifier);
        SimpleReport report = v.validateDocument().getSimpleReport();

        String id = report.getFirstSignatureId();
        assertThat(report.getSignaturesCount()).isEqualTo(1);
        assertThat(report.getSignatureFormat(id)).isEqualTo(SignatureLevel.PAdES_BASELINE_LT);
        assertThat(report.getIndication(id).name()).as("indication %s / %s", report.getIndication(id), report.getSubIndication(id))
                .isEqualTo("TOTAL_PASSED");
    }
}
