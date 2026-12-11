package ae.bcbpsolutions.platform.augmenter.extend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ae.bcbpsolutions.platform.augmenter.dss.Extender;
import ae.bcbpsolutions.platform.augmenter.testsupport.BtFactory;
import ae.bcbpsolutions.platform.augmenter.testsupport.Stack;
import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** An abandoned worker (EU DSS and PDFBox can ignore an interrupt) keeps its thread, so it keeps counting against the limit. */
class ExtendServiceBoundTest {
    @Test
    void selfCheckGrowthCapFollowsTheCrlCap() {
        byte[] in = "%PDF-1.7\n%%EOF\n".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        byte[] update = new byte[3 * 1024 * 1024];
        java.util.Arrays.fill(update, (byte) ' ');
        byte[] tail = "\nxref\n0 1\ntrailer\nstartxref\n9\n%%EOF\n".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        byte[] out = new byte[in.length + update.length + tail.length];
        System.arraycopy(in, 0, out, 0, in.length);
        System.arraycopy(update, 0, out, in.length, update.length);
        System.arraycopy(tail, 0, out, in.length + update.length, tail.length);
        assertThat(SelfCheck.verify(in, out)).contains("larger than the allowed growth");
        assertThat(SelfCheck.verify(in, out, 11L * 1024 * 1024)).isNull();
    }

    @TempDir
    Path dir;

    @Test
    void workersThatIgnoreTheDeadlineNeverExceedThePool() throws Exception {
        Stack stack = new Stack(dir);
        byte[] bt = BtFactory.signBT(stack.pki, BtFactory.pdf("plain"));
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        Extender stubborn = pdf -> {
            started.incrementAndGet();
            while (release.getCount() > 0) {
                try {
                    release.await();
                } catch (InterruptedException ignored) {
                    // ignores the interrupt, as a CPU-bound parser would
                }
            }
            return pdf;
        };
        ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS, new SynchronousQueue<>());
        ExtendService svc = new ExtendService(new ShapeChecker(), stubborn, pool, Duration.ofMillis(100));
        try {
            for (int i = 0; i < 2; i++) {
                assertThatThrownBy(() -> svc.extend(bt)).isInstanceOf(ExtendException.class)
                        .satisfies(e -> assertThat(((ExtendException) e).reason()).isEqualTo("internal"));
            }
            // Both threads are abandoned but still busy: the third request is refused, not queued and not given a new thread.
            assertThatThrownBy(() -> svc.extend(bt)).isInstanceOf(ExtendException.class)
                    .satisfies(e -> {
                        assertThat(((ExtendException) e).reason()).isEqualTo("busy");
                        assertThat(((ExtendException) e).status()).isEqualTo(503);
                    });
            assertThat(pool.getPoolSize()).isLessThanOrEqualTo(2);
            assertThat(started.get()).isEqualTo(2);
        } finally {
            release.countDown();
            stack.close();
            pool.shutdownNow();
        }
    }
}
