package ae.bcbpsolutions.platform.augmenter.extend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ae.bcbpsolutions.platform.augmenter.testsupport.BtFactory;
import ae.bcbpsolutions.platform.augmenter.testsupport.Stack;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** LLD 15.2 / 6.3: the PKI served over TLS by its own server CA (as OpenBao PKI is), trusted only through AUGMENTER_PKI_CA_FILE. */
class TlsIntegrationTest {
    @TempDir
    Path dir;

    @Test
    void extendsOverTlsAndSurvivesConcurrentRequests() throws Exception {
        try (Stack stack = Stack.tls(dir)) {
            byte[] bt = BtFactory.signBT(stack.pki, BtFactory.pdf("tls"));
            ExtendService svc = stack.service();
            ExecutorService pool = Executors.newFixedThreadPool(6);
            List<Future<byte[]>> fs = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                Callable<byte[]> c = () -> svc.extend(bt);
                fs.add(pool.submit(c));
            }
            for (Future<byte[]> f : fs) {
                assertThat(SelfCheck.verify(bt, f.get())).isNull();
            }
            pool.shutdownNow();
        }
    }

    @Test
    void aServerCertificateFromAnotherCaIsEvidenceUnavailable() throws Exception {
        Path other = dir.resolve("not-the-server-ca.pem");
        try (Stack stack = Stack.tls(dir, env -> {
            try {
                java.nio.file.Files.writeString(other, ae.bcbpsolutions.platform.augmenter.testsupport.TestPki.pem(
                        new ae.bcbpsolutions.platform.augmenter.testsupport.TestPki("http://x").root.cert()));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            env.put("AUGMENTER_PKI_CA_FILE", other.toString());
            return env;
        })) {
            byte[] bt = BtFactory.signBT(stack.pki, BtFactory.pdf("tls-wrong-ca"));
            assertThatThrownBy(() -> stack.service().extend(bt)).isInstanceOfSatisfying(ExtendException.class, e -> {
                assertThat(e.code()).isEqualTo(ExtendException.Code.EVIDENCE_UNAVAILABLE);
                assertThat(e.reason()).isEqualTo("pki_tls");
            });
        }
    }
}
