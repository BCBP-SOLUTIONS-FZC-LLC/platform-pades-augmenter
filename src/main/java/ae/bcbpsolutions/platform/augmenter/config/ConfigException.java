package ae.bcbpsolutions.platform.augmenter.config;

/** Invalid configuration: the pod must stop before readiness (LLD 13). Messages name variables, never values of secrets or content. */
public final class ConfigException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ConfigException(final String message) {
        super(message);
    }

    public ConfigException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
