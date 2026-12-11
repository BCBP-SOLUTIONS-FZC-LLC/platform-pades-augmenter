package ae.bcbpsolutions.platform.augmenter.limits;

import java.time.Duration;

/**
 * The time a request has left, for code that runs on its worker thread and cannot be handed it as an argument (EU DSS calls the
 * PKI loader). Without it a slow PKI could spend the read timeout twice per URL, several URLs deep, past the request deadline.
 */
public final class RequestBudget {
    /** What the worker keeps back for the rest of the work (verdict, self-check) and for its answer to win the race with the caller's wait. */
    public static final Duration MARGIN = Duration.ofMillis(100);

    private static final ThreadLocal<Long> DEADLINE = new ThreadLocal<>();

    private RequestBudget() {
    }

    /** Starts the budget of the calling thread: {@code limit} from now, less {@link #MARGIN}. */
    public static void start(final Duration limit) {
        DEADLINE.set(System.nanoTime() + limit.minus(MARGIN).toNanos());
    }

    public static void clear() {
        DEADLINE.remove();
    }

    /** @return the time left, possibly zero or negative, or null when no budget was started on this thread */
    public static Duration remaining() {
        Long d = DEADLINE.get();
        return d == null ? null : Duration.ofNanos(d - System.nanoTime());
    }
}
