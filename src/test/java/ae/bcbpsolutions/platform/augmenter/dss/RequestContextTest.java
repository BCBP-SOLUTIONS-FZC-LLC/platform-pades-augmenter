package ae.bcbpsolutions.platform.augmenter.dss;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

/** The context is bound to a pooled worker thread: it must never survive the request on that thread. */
class RequestContextTest {
    @Test
    void isClearedAfterNormalAndExceptionalExit() throws Exception {
        var pool = Executors.newSingleThreadExecutor();
        try {
            assertThat(pool.submit(() -> {
                try (RequestContext c = RequestContext.open()) {
                    assertThat(RequestContext.current()).isSameAs(c);
                }
                return RequestContext.current();
            }).get()).isNull();
            assertThat(pool.submit(() -> {
                try (RequestContext ignored = RequestContext.open()) {
                    throw new IllegalStateException("boom");
                } catch (IllegalStateException e) {
                    return RequestContext.current();
                }
            }).get()).isNull();
            // The same (reused) thread sees no context at the start of the next task.
            assertThat(pool.submit(RequestContext::current).get()).isNull();
        } finally {
            pool.shutdownNow();
        }
    }
}
