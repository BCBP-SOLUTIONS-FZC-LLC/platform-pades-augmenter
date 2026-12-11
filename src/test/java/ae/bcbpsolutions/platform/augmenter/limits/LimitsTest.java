package ae.bcbpsolutions.platform.augmenter.limits;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class LimitsTest {
    /** A stream that lies: it yields more bytes than any declared length. */
    static InputStream stream(final int n) {
        return new ByteArrayInputStream(new byte[n]);
    }

    @Test
    void bodyReaderReadsUpToTheCap() throws Exception {
        assertThat(BodyReader.read(stream(0), 100, 0)).isEmpty();
        assertThat(BodyReader.read(stream(10), 100, 10)).hasSize(10);
        assertThat(BodyReader.read(stream(100), 100, -1)).hasSize(100);
        assertThat(BodyReader.read(stream(30_000), 100_000, -1)).hasSize(30_000);
    }

    @Test
    void bodyReaderGivesUpOnASlowSender() {
        InputStream trickle = new InputStream() {
            @Override
            public int read() throws java.io.IOException {
                return read(new byte[1], 0, 1);
            }

            @Override
            public int read(final byte[] b, final int off, final int len) throws java.io.IOException {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    throw new java.io.IOException(e);
                }
                b[off] = 1;
                return 1;
            }
        };
        long deadline = System.nanoTime() + Duration.ofMillis(150).toNanos();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> BodyReader.read(trickle, 1_000_000, 1_000_000, deadline))
                .isInstanceOf(BodyReader.ReadTimeoutException.class);
    }

    @Test
    void bodyReaderUsesOneExactBufferForAnHonestLength() throws Exception {
        byte[] body = new byte[50_000];
        assertThat(BodyReader.read(new ByteArrayInputStream(body), 100_000, 50_000)).hasSize(50_000);
        assertThat(BodyReader.read(new ByteArrayInputStream(body), 100_000, 50_000, System.nanoTime() + 10_000_000_000L)).hasSize(50_000);
    }

    @Test
    void bodyReaderRefusesMoreThanTheCapEvenWhenTheDeclaredLengthLies() throws Exception {
        assertThat(BodyReader.read(stream(101), 100, 5)).isNull();
        assertThat(BodyReader.read(stream(100_001), 100_000, -1)).isNull();
    }

    @Test
    void gateAdmitsUpToTheLimitThenTimesOutThenReleases() {
        ConcurrencyGate g = new ConcurrencyGate(2, Duration.ofMillis(30));
        ConcurrencyGate.Permit a = g.tryAcquire();
        ConcurrencyGate.Permit b = g.tryAcquire();
        assertThat(g.inflight()).isEqualTo(2);
        assertThat(g.tryAcquire()).isNull();
        a.close();
        a.close(); // idempotent
        assertThat(g.inflight()).isEqualTo(1);
        ConcurrencyGate.Permit c = g.tryAcquire();
        assertThat(c).isNotNull();
        b.close();
        c.close();
        assertThat(g.inflight()).isZero();
    }

    @Test
    void drainingRefusesNewRequestsAndTurnsReadinessOff() {
        ConcurrencyGate g = new ConcurrencyGate(2, Duration.ofMillis(30));
        ReadinessGate r = new ReadinessGate();
        r.attach(g);
        assertThat(r.ready()).isTrue();
        r.beginShutdown();
        assertThat(r.ready()).isFalse();
        assertThat(g.draining()).isTrue();
        assertThat(g.tryAcquire()).isNull();
    }
}
