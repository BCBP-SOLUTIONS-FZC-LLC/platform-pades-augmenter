package ae.bcbpsolutions.platform.augmenter.pki;

import static org.assertj.core.api.Assertions.assertThat;

import ae.bcbpsolutions.platform.augmenter.testsupport.TestPki;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509v2CRLBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.Test;

/** LLD 6.4: expiry with margin, bound, single-flight. */
class CrlCacheTest {
    static final long NOW = 1_800_000_000_000L;
    final AtomicLong clock = new AtomicLong(NOW);

    static byte[] crl(final TestPki pki, final long nextUpdate) throws Exception {
        X509v2CRLBuilder b = new X509v2CRLBuilder(new X500Name(pki.root.cert().getSubjectX500Principal().getName()),
                new java.util.Date(NOW - 3600_000L));
        if (nextUpdate > 0) {
            b.setNextUpdate(new java.util.Date(nextUpdate));
        }
        return b.build(new JcaContentSignerBuilder("SHA256withECDSA").build(pki.root.key().getPrivate())).getEncoded();
    }

    @Test
    void cachesUntilNextUpdateMinusSixtySeconds() throws Exception {
        TestPki pki = new TestPki("http://x");
        byte[] c = crl(pki, NOW + 600_000L);
        CrlCache cache = new CrlCache(4, clock::get, PkiObserver.NONE);
        AtomicInteger loads = new AtomicInteger();
        assertThat(cache.get("u", () -> {
            loads.incrementAndGet();
            return c;
        })).isSameAs(c);
        clock.set(NOW + 539_000L); // 1 s before nextUpdate - 60 s
        cache.get("u", () -> {
            loads.incrementAndGet();
            return c;
        });
        assertThat(loads).hasValue(1);
        clock.set(NOW + 540_000L); // at nextUpdate - 60 s: expired
        cache.get("u", () -> {
            loads.incrementAndGet();
            return c;
        });
        assertThat(loads).hasValue(2);
    }

    @Test
    void doesNotCacheUnparseableShortLivedOrOpenEndedCrls() throws Exception {
        TestPki pki = new TestPki("http://x");
        CrlCache cache = new CrlCache(4, clock::get, PkiObserver.NONE);
        cache.get("garbage", () -> new byte[] {1, 2, 3});
        cache.get("short", () -> {
            try {
                return crl(pki, NOW + 30_000L);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        cache.get("open", () -> {
            try {
                return crl(pki, 0);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(cache.size()).isZero();
    }

    @Test
    void isBoundedAndEvictsTheSoonestToExpire() throws Exception {
        TestPki pki = new TestPki("http://x");
        CrlCache cache = new CrlCache(2, clock::get, PkiObserver.NONE);
        cache.get("a", () -> bytes(pki, NOW + 900_000L));
        cache.get("b", () -> bytes(pki, NOW + 700_000L));
        cache.get("c", () -> bytes(pki, NOW + 800_000L));
        assertThat(cache.size()).isEqualTo(2);
        AtomicInteger loads = new AtomicInteger();
        cache.get("a", () -> {
            loads.incrementAndGet();
            return bytes(pki, NOW + 900_000L);
        });
        cache.get("b", () -> {
            loads.incrementAndGet();
            return bytes(pki, NOW + 700_000L);
        });
        assertThat(loads).hasValue(1); // "b" was evicted, "a" and "c" stayed
    }

    private static byte[] bytes(final TestPki pki, final long next) {
        try {
            return crl(pki, next);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void concurrentMissesCollapseIntoOneFetch() throws Exception {
        TestPki pki = new TestPki("http://x");
        byte[] c = crl(pki, NOW + 900_000L);
        CrlCache cache = new CrlCache(4, clock::get, PkiObserver.NONE);
        AtomicInteger loads = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService ex = Executors.newFixedThreadPool(8);
        java.util.List<Future<byte[]>> fs = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) {
            fs.add(ex.submit(() -> {
                start.await();
                return cache.get("u", () -> {
                    loads.incrementAndGet();
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return c;
                });
            }));
        }
        start.countDown();
        for (Future<byte[]> f : fs) {
            assertThat(f.get()).isEqualTo(c);
        }
        ex.shutdown();
        assertThat(loads).hasValue(1);
    }
}
