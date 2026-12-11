package ae.bcbpsolutions.platform.augmenter.extend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ae.bcbpsolutions.platform.augmenter.testsupport.BtFactory;
import ae.bcbpsolutions.platform.augmenter.testsupport.PkiServer;
import ae.bcbpsolutions.platform.augmenter.testsupport.Stack;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** LLD 8.1: every error row, and the success path, through the real DSS stack against a fault-injecting PKI. */
class ExtendServiceTest {
    @TempDir
    Path dir;
    Stack stack;
    byte[] bt;
    ExtendService svc;

    @BeforeEach
    void setUp() throws Exception {
        stack = new Stack(dir);
        bt = BtFactory.signBT(stack.pki, BtFactory.pdf("plain"));
        svc = stack.service();
    }

    @AfterEach
    void tearDown() {
        stack.close();
    }

    private ExtendException fails(final byte[] in) {
        return (ExtendException) catchThrowable(in);
    }

    private Throwable catchThrowable(final byte[] in) {
        try {
            svc.extend(in);
        } catch (RuntimeException e) {
            return e;
        }
        throw new AssertionError("expected a failure");
    }

    private void expect(final ExtendException e, final ExtendException.Code code, final String chain, final String reason, final int status) {
        assertThat(e.code()).isEqualTo(code);
        assertThat(e.chain()).isEqualTo(chain);
        assertThat(e.reason()).isEqualTo(reason);
        assertThat(e.status()).isEqualTo(status);
    }

    @Test
    void successExtendsToBLtWithOneIncrementalUpdate() {
        byte[] out = svc.extend(bt);
        assertThat(out.length).isGreaterThan(bt.length);
        assertThat(Arrays.equals(bt, 0, bt.length, out, 0, bt.length)).isTrue(); // AUG-P2
        assertThat(SelfCheck.verify(bt, out)).isNull();
        assertThat(new String(out, bt.length, out.length - bt.length, java.nio.charset.StandardCharsets.ISO_8859_1))
                .contains("/DSS").contains("/VRI").contains("/OCSPs").contains("/CRLs");
        assertThat(stack.server.ocspHits.get()).isEqualTo(2); // one per leaf, no cache
    }

    @Test
    void revokedSignerIsRevokedSigner() {
        stack.server.ocsp.put("seal", PkiServer.Ocsp.REVOKED);
        ExtendException e = fails(bt);
        expect(e, ExtendException.Code.REVOKED, "signer", "revoked_signer", 422);
        assertThat(e.certInfo()).contains("serial=").contains("issuer=");
    }

    @Test
    void unknownSignerIsRevokedSigner() {
        stack.server.ocsp.put("seal", PkiServer.Ocsp.UNKNOWN);
        expect(fails(bt), ExtendException.Code.REVOKED, "signer", "revoked_signer", 422);
    }

    @Test
    void revokedTsaLeafIsRevokedTsa() {
        stack.server.ocsp.put("tsa", PkiServer.Ocsp.REVOKED); // EU DSS alone would not refuse this (AUG-R-1)
        expect(fails(bt), ExtendException.Code.REVOKED, "tsa", "revoked_tsa", 422);
    }

    @Test
    void unknownTsaLeafIsRevokedTsa() {
        stack.server.ocsp.put("tsa", PkiServer.Ocsp.UNKNOWN);
        expect(fails(bt), ExtendException.Code.REVOKED, "tsa", "revoked_tsa", 422);
    }

    @Test
    void revokedSealingIntermediateIsRevokedSigner() {
        stack.server.crl = PkiServer.Crl.REVOKE_SEAL_INT; // EU DSS reports this only as "missing" for the leaf
        expect(fails(bt), ExtendException.Code.REVOKED, "signer", "revoked_signer", 422);
    }

    @Test
    void revokedTsaIntermediateIsRevokedTsa() {
        stack.server.crl = PkiServer.Crl.REVOKE_TSA_INT;
        expect(fails(bt), ExtendException.Code.REVOKED, "tsa", "revoked_tsa", 422);
    }

    @Test
    void ocspResponderDownIsEvidenceUnavailable() {
        stack.server.ocsp.put("seal", PkiServer.Ocsp.DOWN);
        expect(fails(bt), ExtendException.Code.EVIDENCE_UNAVAILABLE, null, "pki_unreachable", 503);
        assertThat(stack.server.ocspHits.get()).isGreaterThanOrEqualTo(2); // retried once
    }

    @Test
    void ocspProducedBeforeSignatureTimeIsStale() {
        stack.server.ocsp.put("seal", PkiServer.Ocsp.STALE);
        expect(fails(bt), ExtendException.Code.EVIDENCE_UNAVAILABLE, null, "stale_evidence", 503);
    }

    @Test
    void sha1SignedOcspIsRefused() {
        stack.server.ocsp.put("seal", PkiServer.Ocsp.SHA1);
        ExtendException e = fails(bt);
        assertThat(e.code()).isEqualTo(ExtendException.Code.EVIDENCE_UNAVAILABLE);
        assertThat(e.status()).isEqualTo(503);
    }

    @Test
    void expiredCrlIsEvidenceUnavailable() {
        stack.server.crl = PkiServer.Crl.EXPIRED;
        expect(fails(bt), ExtendException.Code.EVIDENCE_UNAVAILABLE, null, "pki_invalid_response", 503);
    }

    @Test
    void crlDownIsEvidenceUnavailable() {
        stack.server.crl = PkiServer.Crl.DOWN;
        expect(fails(bt), ExtendException.Code.EVIDENCE_UNAVAILABLE, null, "pki_unreachable", 503);
    }

    @Test
    void crlDownWithCurrentCachedCrlStillSucceeds() {
        svc.extend(bt);
        assertThat(stack.crlCache.size()).isEqualTo(1);
        stack.server.crl = PkiServer.Crl.DOWN;
        assertThat(svc.extend(bt)).isNotEmpty(); // LLD 9.2: served from the cache
        assertThat(stack.server.crlHits.get()).isEqualTo(1);
    }

    @Test
    void urlOutsideThePrefixIsRefused() throws Exception {
        try (Stack s = new Stack(dir.resolve("x").toFile().mkdirs() ? dir.resolve("x") : dir, m -> m, "http://127.0.0.1:9/never/")) {
            byte[] in = BtFactory.signBT(s.pki, BtFactory.pdf("plain"));
            assertThatThrownBy(() -> s.service().extend(in)).isInstanceOfSatisfying(ExtendException.class,
                    e -> expect(e, ExtendException.Code.EVIDENCE_UNAVAILABLE, null, "url_not_allowed", 503));
            assertThat(s.server.ocspHits.get()).isZero(); // nothing reached the server
        }
    }

    @Test
    void shapeFailuresAreBadInput() throws Exception {
        expect(fails("not a pdf".getBytes()), ExtendException.Code.BAD_INPUT, null, "bad_pdf", 400);
        expect(fails(BtFactory.pdf("unsigned")), ExtendException.Code.BAD_INPUT, null, "signature_count", 400);
        expect(fails(BtFactory.signBB(stack.pki, BtFactory.pdf("bb"))), ExtendException.Code.BAD_INPUT, null, "no_timestamp", 400);
        expect(fails(BtFactory.signBT(stack.pki, bt)), ExtendException.Code.BAD_INPUT, null, "signature_count", 400);
        expect(fails(svc.extend(bt)), ExtendException.Code.BAD_INPUT, null, "dss_present", 400);
    }

    @Test
    void selfCheckFailureIsUnavailable500() {
        ExtendService bad = stack.service(pdf -> {
            byte[] out = stack.dss().extend(pdf);
            out[10] ^= 1; // the signed revision changed
            return out;
        });
        assertThatThrownBy(() -> bad.extend(bt)).isInstanceOfSatisfying(ExtendException.class,
                e -> expect(e, ExtendException.Code.UNAVAILABLE, null, "self_check_failed", 500));
    }

    @Test
    void unexpectedExceptionIsUnavailable500() {
        ExtendService bad = stack.service(pdf -> {
            throw new IllegalStateException("boom");
        });
        assertThatThrownBy(() -> bad.extend(bt)).isInstanceOfSatisfying(ExtendException.class,
                e -> expect(e, ExtendException.Code.UNAVAILABLE, null, "internal", 500));
    }

    @Test
    void deadlineAbandonsTheWork() throws Exception {
        java.util.concurrent.atomic.AtomicBoolean interrupted = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        ExtendService slow = stack.service(pdf -> {
            try {
                Thread.sleep(30_000);
            } catch (InterruptedException e) {
                interrupted.set(true);
                done.countDown();
                throw new IOException("interrupted");
            }
            return pdf;
        }, java.time.Duration.ofMillis(500));
        long t0 = System.nanoTime();
        assertThatThrownBy(() -> slow.extend(bt)).isInstanceOfSatisfying(ExtendException.class,
                e -> expect(e, ExtendException.Code.UNAVAILABLE, null, "internal", 503));
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(3000);
        assertThat(done.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(interrupted).isTrue();
    }

    @Test
    void aChainThatDoesNotReachThePlatformRootIsBadInputNotAnOutage() throws Exception {
        java.security.cert.X509Certificate foreignRoot = new ae.bcbpsolutions.platform.augmenter.testsupport.TestPki("http://unused").root.cert();
        ExtendService foreign = new ExtendService(new ShapeChecker(java.util.List.of(foreignRoot), java.util.List.of()),
                pdf -> {
                    throw new AssertionError("DSS must not be reached");
                }, stack.executor, java.time.Duration.ofSeconds(30));
        assertThatThrownBy(() -> foreign.extend(bt)).isInstanceOf(ExtendException.class).satisfies(e -> {
            ExtendException x = (ExtendException) e;
            assertThat(x.code()).isEqualTo(ExtendException.Code.BAD_INPUT);
            assertThat(x.status()).isEqualTo(400);
            assertThat(x.getMessage()).contains("Platform Root");
        });
    }
}
