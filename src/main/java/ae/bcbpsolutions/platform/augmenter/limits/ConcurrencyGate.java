package ae.bcbpsolutions.platform.augmenter.limits;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** At most N requests per pod; waiting is bounded by the queue wait (LLD 9.1). Refuses everything once draining. */
public final class ConcurrencyGate {
    private final Semaphore slots;
    private final int max;
    private final long waitNanos;
    private final AtomicBoolean draining = new AtomicBoolean();

    public ConcurrencyGate(final int max, final java.time.Duration queueWait) {
        this.slots = new Semaphore(max, true);
        this.max = max;
        this.waitNanos = queueWait.toNanos();
    }

    /** A held slot. */
    public final class Permit implements AutoCloseable {
        private final AtomicBoolean released = new AtomicBoolean();

        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                slots.release();
            }
        }
    }

    /** @return a permit, or null when none became free in time or the pod is draining */
    public Permit tryAcquire() {
        if (draining.get()) {
            return null;
        }
        try {
            return slots.tryAcquire(waitNanos, TimeUnit.NANOSECONDS) ? new Permit() : null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    public int inflight() {
        return max - slots.availablePermits();
    }

    public void drain() {
        draining.set(true);
    }

    public boolean draining() {
        return draining.get();
    }
}
