package ae.bcbpsolutions.platform.augmenter.dss;

import eu.europa.esig.dss.alert.ExceptionOnStatusAlert;
import eu.europa.esig.dss.alert.status.Status;
import java.util.List;

/** An {@link ExceptionOnStatusAlert} that first records which alert fired and for which DSS ids (AUG-OQ-8). */
final class CapturingAlert extends ExceptionOnStatusAlert {
    private final RequestContext.AlertKind kind;

    CapturingAlert(final RequestContext.AlertKind kind) {
        this.kind = kind;
    }

    @Override
    public void alert(final Status status) {
        RequestContext c = RequestContext.current();
        if (c != null) {
            c.alert(new RequestContext.AlertRecord(kind, List.copyOf(status.getRelatedObjectIds())));
        }
        super.alert(status);
    }
}
