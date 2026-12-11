package ae.bcbpsolutions.platform.augmenter.pki;

import eu.europa.esig.dss.spi.exception.DSSExternalResourceException;

/** A PKI fetch that failed or was refused. The message never contains response bytes. */
public final class PkiFetchException extends DSSExternalResourceException {
    private static final long serialVersionUID = 1L;
    private final PkiReason reason;

    public PkiFetchException(final PkiReason reason, final String message, final Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public PkiReason reason() {
        return reason;
    }
}
