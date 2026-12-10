package ae.bcbpsolutions.platform.augmenter.pki;

import java.security.cert.CRLException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509CRL;
import java.io.ByteArrayInputStream;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * In-memory CRL cache (LLD 6.4): keyed by URL, valid until nextUpdate minus 60 s, bounded, and concurrent misses
 * for one URL collapse into a single fetch. OCSP responses never come through here.
 */
public final class CrlCache {
    static final long MARGIN_MILLIS = 60_000L;

    private record Entry(byte[] bytes, long expiresAt) {
    }

    private final int maxEntries;
    private final LongSupplier clock;
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final PkiObserver observer;

    public CrlCache(final int maxEntries, final LongSupplier clock, final PkiObserver observer) {
        this.maxEntries = maxEntries;
        this.clock = clock;
        this.observer = observer;
    }

    /** Drops every entry. Used by tests; a deployment never needs it (CRLs expire by nextUpdate). */
    public void clear() {
        entries.clear();
        observer.crlCacheSize(0);
    }

    public int size() {
        return entries.size();
    }

    /** Returns the cached CRL for the URL, or loads it (once, even under concurrency) and caches it. */
    public byte[] get(final String url, final Supplier<byte[]> loader) {
        Entry e = entries.get(url);
        if (e != null && e.expiresAt() > clock.getAsLong()) {
            return e.bytes();
        }
        ReentrantLock lock = locks.computeIfAbsent(url, k -> new ReentrantLock());
        lock.lock();
        try {
            e = entries.get(url);
            if (e != null && e.expiresAt() > clock.getAsLong()) {
                return e.bytes();
            }
            byte[] fresh = loader.get();
            store(url, fresh);
            return fresh;
        } finally {
            lock.unlock();
        }
    }

    private void store(final String url, final byte[] crl) {
        long expiry;
        try {
            X509CRL parsed = (X509CRL) CertificateFactory.getInstance("X.509").generateCRL(new ByteArrayInputStream(crl));
            if (parsed.getNextUpdate() == null) {
                return;
            }
            expiry = parsed.getNextUpdate().getTime() - MARGIN_MILLIS;
        } catch (CRLException | CertificateException e) {
            return; // unparseable: DSS will reject it; never cache it
        }
        long now = clock.getAsLong();
        if (expiry <= now) {
            return;
        }
        entries.values().removeIf(x -> x.expiresAt() <= now);
        while (entries.size() >= maxEntries && !entries.containsKey(url)) {
            entries.entrySet().stream().min(Comparator.comparingLong(x -> x.getValue().expiresAt()))
                    .ifPresent(x -> entries.remove(x.getKey()));
        }
        entries.put(url, new Entry(crl, expiry));
        observer.crlCacheSize(entries.size());
    }
}
