package ae.bcbpsolutions.platform.augmenter.limits;

import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Readiness turns false first on shutdown, then the pod drains (LLD 14.1). */
@Component
public final class ReadinessGate {
    private volatile boolean shuttingDown;
    private volatile ConcurrencyGate gate;

    public void attach(final ConcurrencyGate g) {
        this.gate = g;
    }

    @EventListener
    void onClose(final ContextClosedEvent e) {
        beginShutdown();
    }

    public void beginShutdown() {
        shuttingDown = true;
        ConcurrencyGate g = gate;
        if (g != null) {
            g.drain();
        }
    }

    public boolean ready() {
        return !shuttingDown;
    }
}
