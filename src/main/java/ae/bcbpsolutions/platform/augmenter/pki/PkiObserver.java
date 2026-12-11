package ae.bcbpsolutions.platform.augmenter.pki;

/** Callbacks for metrics and the per-request reason record, kept out of the loader's logic. */
public interface PkiObserver {
    /** One PKI call finished. dependency is "ocsp" or "crl"; outcome "success" or "error". */
    void call(String dependency, String operation, String outcome, long nanos);

    /** A call failed or was refused for the given reason. */
    void failure(PkiReason reason);

    /** The CRL cache size changed. */
    default void crlCacheSize(final int entries) {
    }

    PkiObserver NONE = new PkiObserver() {
        @Override
        public void call(final String dependency, final String operation, final String outcome, final long nanos) {
        }

        @Override
        public void failure(final PkiReason reason) {
        }
    };
}
