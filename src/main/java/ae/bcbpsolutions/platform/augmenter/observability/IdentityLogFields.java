package ae.bcbpsolutions.platform.augmenter.observability;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.fasterxml.jackson.core.JsonGenerator;
import java.io.IOException;
import java.util.Locale;
import java.util.function.Function;
import net.logstash.logback.composite.AbstractJsonProvider;

/**
 * Writes {@code level} (lowercase, as the Go logger) and the identity fields {@code domain}, {@code service} and {@code environment} on every log line (LLD 12.1), from the variables and with the
 * precedence of {@code platform-gincommon}: domain from OBSERVABILITY_DOMAIN; environment from APP_ENV, else ENVIRONMENT
 * (lowercased); service from OTEL_SERVICE_NAME, else APP_NAME. Registered in {@code logback.xml}.
 */
public final class IdentityLogFields extends AbstractJsonProvider<ILoggingEvent> {
    private static volatile Function<String, String> env = System::getenv;

    /** For tests: where the variables come from. */
    public static void useEnvironment(final Function<String, String> source) {
        env = source;
    }

    private static String first(final String... names) {
        for (String n : names) {
            String v = env.apply(n);
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    @Override
    public void writeTo(final JsonGenerator g, final ILoggingEvent event) throws IOException {
        g.writeStringField("level", event.getLevel().toString().toLowerCase(Locale.ROOT));
        g.writeStringField("domain", first("OBSERVABILITY_DOMAIN"));
        g.writeStringField("service", first("OTEL_SERVICE_NAME", "APP_NAME"));
        g.writeStringField("environment", first("APP_ENV", "ENVIRONMENT").toLowerCase(Locale.ROOT));
    }
}
