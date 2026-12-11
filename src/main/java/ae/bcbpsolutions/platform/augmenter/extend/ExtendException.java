package ae.bcbpsolutions.platform.augmenter.extend;

/** A failed extension with everything the API and the log need: stable code, chain, bounded reason, HTTP status. */
public final class ExtendException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** Stable error codes (LLD 4.2, 8.1). */
    public enum Code {
        BAD_INPUT("bad_input"), REVOKED("revoked"), EVIDENCE_UNAVAILABLE("evidence_unavailable"), UNAVAILABLE("unavailable");

        private final String wire;

        Code(final String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }
    }

    private final Code code;
    private final String chain;
    private final String reason;
    private final int status;
    private final String certInfo;

    public ExtendException(final Code code, final String chain, final String reason, final int status, final String message,
            final String certInfo, final Throwable cause) {
        super(message, cause, false, false);
        this.code = code;
        this.chain = chain;
        this.reason = reason;
        this.status = status;
        this.certInfo = certInfo;
    }

    public static ExtendException badInput(final String reason, final String message) {
        return new ExtendException(Code.BAD_INPUT, null, reason, 400, message, null, null);
    }

    public static ExtendException tooLarge() {
        return new ExtendException(Code.BAD_INPUT, null, "too_large", 413, "request is larger than the allowed size", null, null);
    }

    public static ExtendException evidence(final String reason, final String message, final Throwable cause) {
        return new ExtendException(Code.EVIDENCE_UNAVAILABLE, null, reason, 503, message, null, cause);
    }

    public static ExtendException revoked(final String chain, final String certInfo) {
        return new ExtendException(Code.REVOKED, chain, "revoked_" + chain, 422,
                "certificate in the " + chain + " chain is revoked", certInfo, null);
    }

    public static ExtendException unavailable(final String reason, final int status, final String message, final Throwable cause) {
        return new ExtendException(Code.UNAVAILABLE, null, reason, status, message, null, cause);
    }

    public Code code() {
        return code;
    }

    public String chain() {
        return chain;
    }

    public String reason() {
        return reason;
    }

    public int status() {
        return status;
    }

    /** Serial and issuer of the affected certificate, for revoked only (LLD 11 item 5). */
    public String certInfo() {
        return certInfo;
    }
}
