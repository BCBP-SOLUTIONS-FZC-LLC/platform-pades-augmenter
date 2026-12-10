package ae.bcbpsolutions.platform.augmenter.contract;

import static org.assertj.core.api.Assertions.assertThat;

import ae.bcbpsolutions.platform.augmenter.config.Settings;
import ae.bcbpsolutions.platform.augmenter.config.SettingsLoader;
import ae.bcbpsolutions.platform.augmenter.dss.DssExtender;
import ae.bcbpsolutions.platform.augmenter.dss.DssServiceFactory;
import ae.bcbpsolutions.platform.augmenter.extend.ExtendService;
import ae.bcbpsolutions.platform.augmenter.extend.ShapeChecker;
import ae.bcbpsolutions.platform.augmenter.testsupport.Env;
import ae.bcbpsolutions.platform.augmenter.testsupport.TestPki;
import eu.europa.esig.dss.spi.client.http.DataLoader;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.bouncycastle.asn1.x509.AccessDescription;
import org.bouncycastle.asn1.x509.AuthorityInformationAccess;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.cert.jcajce.JcaX509CertificateHolder;
import org.bouncycastle.cert.ocsp.BasicOCSPResp;
import org.bouncycastle.cert.ocsp.OCSPResp;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * LLD 15.3: the SL-R-1 fixture {@code eudss-augmented.pdf} is reproduced from this service's code path when the evidence is
 * frozen (the OCSP responses and CRL EU DSS embedded the first time). Any EU DSS change shows up as a diff here.
 */
class FrozenEvidenceTest {
    private static final Path DATA = Path.of("src/test/resources/testdata");

    @TempDir
    Path dir;

    /** Serves the frozen responses by the OCSP URL of the leaf each one answers for, and the frozen CRL for any CRL URL. */
    private static final class Frozen implements DataLoader {
        private static final long serialVersionUID = 1L;
        private final transient Map<String, byte[]> ocspByUrl;
        private final transient byte[] crl;

        Frozen(final Map<String, byte[]> ocspByUrl, final byte[] crl) {
            this.ocspByUrl = ocspByUrl;
            this.crl = crl;
        }

        @Override
        public byte[] get(final String url) {
            return crl;
        }

        @Override
        public DataAndUrl get(final List<String> urls) {
            return new DataAndUrl(urls.get(0), crl);
        }

        @Override
        public byte[] post(final String url, final byte[] content) {
            return ocspByUrl.get(url);
        }

        @Override
        public void setContentType(final String contentType) {
        }
    }

    private static List<byte[]> streams(final COSDictionary dss, final String key) throws Exception {
        List<byte[]> out = new ArrayList<>();
        COSArray arr = dss.getCOSArray(COSName.getPDFName(key));
        for (int i = 0; i < arr.size(); i++) {
            try (var in = ((COSStream) arr.getObject(i)).createInputStream()) {
                out.add(in.readAllBytes());
            }
        }
        return out;
    }

    /**
     * EU DSS 6.5.1 is not byte-stable between JVM runs in two places, both found by this test: the second element of the trailer
     * /ID (derived from the clock) and the order of the entries of /Certs (a hash-set iteration order), which also moves object
     * numbers and offsets. So reproduction is exact in everything that carries meaning: the input as a byte prefix, the update's
     * length, the multiset of embedded certificates, CRLs and OCSP responses, the VRI key, and the key sets of the catalog, the DSS
     * dictionary, the VRI entry and the trailer.
     */
    private static void assertSameOutput(final byte[] input, final byte[] actual, final byte[] expected) throws Exception {
        assertThat(actual).hasSameSizeAs(expected);
        assertThat(java.util.Arrays.equals(input, 0, input.length, actual, 0, input.length)).as("AUG-P2: input is a prefix").isTrue();
        try (PDDocument a = Loader.loadPDF(actual); PDDocument e = Loader.loadPDF(expected)) {
            COSDictionary da = a.getDocumentCatalog().getCOSObject().getCOSDictionary(COSName.getPDFName("DSS"));
            COSDictionary de = e.getDocumentCatalog().getCOSObject().getCOSDictionary(COSName.getPDFName("DSS"));
            for (String k : List.of("Certs", "CRLs", "OCSPs")) {
                assertThat(sortedHex(streams(da, k))).as(k).isEqualTo(sortedHex(streams(de, k)));
            }
            assertThat(da.keySet()).isEqualTo(de.keySet());
            COSDictionary va = da.getCOSDictionary(COSName.getPDFName("VRI"));
            COSDictionary ve = de.getCOSDictionary(COSName.getPDFName("VRI"));
            assertThat(va.keySet()).as("VRI key").isEqualTo(ve.keySet());
            assertThat(a.getDocumentCatalog().getCOSObject().keySet()).isEqualTo(e.getDocumentCatalog().getCOSObject().keySet());
            assertThat(a.getDocument().getTrailer().keySet()).isEqualTo(e.getDocument().getTrailer().keySet());
        }
    }

    private static List<String> sortedHex(final List<byte[]> l) {
        return l.stream().map(java.util.HexFormat.of()::formatHex).sorted().toList();
    }

    @Test
    void fixtureIsReproducedFromFrozenEvidence() throws Exception {
        byte[] input = Files.readAllBytes(DATA.resolve("eudss-input-bt.pdf"));
        byte[] expected = Files.readAllBytes(DATA.resolve("eudss-augmented.pdf"));

        COSDictionary dss;
        try (PDDocument d = Loader.loadPDF(expected)) {
            dss = d.getDocumentCatalog().getCOSObject().getCOSDictionary(COSName.getPDFName("DSS"));
            List<X509Certificate> certs = new ArrayList<>();
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            for (byte[] c : streams(dss, "Certs")) {
                certs.add((X509Certificate) cf.generateCertificate(new ByteArrayInputStream(c)));
            }
            Map<String, byte[]> ocspByUrl = new HashMap<>();
            for (byte[] raw : streams(dss, "OCSPs")) {
                BasicOCSPResp r = (BasicOCSPResp) new OCSPResp(raw).getResponseObject();
                var serial = r.getResponses()[0].getCertID().getSerialNumber();
                for (X509Certificate c : certs) {
                    if (c.getSerialNumber().equals(serial) && c.getBasicConstraints() < 0) {
                        AuthorityInformationAccess aia = AuthorityInformationAccess.fromExtensions(
                                new JcaX509CertificateHolder(c).getExtensions());
                        for (AccessDescription ad : aia.getAccessDescriptions()) {
                            if (AccessDescription.id_ad_ocsp.equals(ad.getAccessMethod())
                                    && ad.getAccessLocation().getTagNo() == GeneralName.uniformResourceIdentifier) {
                                ocspByUrl.put(ad.getAccessLocation().getName().toString(), raw);
                            }
                        }
                    }
                }
            }
            assertThat(ocspByUrl).hasSize(2);
            byte[] crl = streams(dss, "CRLs").get(0);

            TestPki any = new TestPki("http://unused"); // only to build a valid environment; the files are replaced below
            Map<String, String> env = Env.valid(dir, any, "http://unused.invalid/");
            String pem = Files.readString(DATA.resolve("eudss-pki.pem"));
            List<String> blocks = new ArrayList<>();
            var m = java.util.regex.Pattern.compile("-----BEGIN CERTIFICATE-----.*?-----END CERTIFICATE-----\n", java.util.regex.Pattern.DOTALL)
                    .matcher(pem);
            while (m.find()) {
                blocks.add(m.group());
            }
            Files.writeString(Path.of(env.get("AUGMENTER_TRUST_ROOTS_FILE")), blocks.get(0));
            Files.writeString(Path.of(env.get("AUGMENTER_TRUST_INTERMEDIATES_FILE")), blocks.get(1) + blocks.get(2));
            Settings settings = SettingsLoader.load(env::get);

            ExecutorService ex = Executors.newCachedThreadPool();
            try {
                ExtendService svc = new ExtendService(new ShapeChecker(),
                        new DssExtender(DssServiceFactory.create(settings, new Frozen(ocspByUrl, crl))), ex, Duration.ofSeconds(30));
                byte[] actual = svc.extend(input);
                if (!java.util.Arrays.equals(actual, expected)) {
                    Files.createDirectories(Path.of("target"));
                    Files.write(Path.of("target/frozen-actual.pdf"), actual); // for diffing a mismatch
                }
                assertSameOutput(input, actual, expected);
            } finally {
                ex.shutdownNow();
            }
        }
    }
}
