package ae.bcbpsolutions.platform.augmenter.pki;

/** Bounded failure reasons of LLD 12.2 that originate in the PKI path. */
public enum PkiReason {
    URL_NOT_ALLOWED("url_not_allowed"),
    PKI_TLS("pki_tls"),
    PKI_UNREACHABLE("pki_unreachable"),
    PKI_INVALID_RESPONSE("pki_invalid_response");

    private final String label;

    PkiReason(final String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
