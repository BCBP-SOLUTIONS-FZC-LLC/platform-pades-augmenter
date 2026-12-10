package ae.bcbpsolutions.platform.augmenter.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The HTTP server metric of {@code platform-gincommon}'s middleware, under the same names and labels (LLD 12.2), replacing Spring's
 * {@code http.server.requests}. Only sizes and the route are observed: the body is never read or copied here.
 *
 * <p>{@code route} is a fixed value: the API route, or {@code unknown}. Never the raw path.
 */
public final class HttpMetricsFilter extends OncePerRequestFilter {
    static final String API_ROUTE = "/v1/extend";
    static final String UNMATCHED = "unknown"; // the Standard's value for an unmatched route

    private final MeterRegistry registry;
    private final AtomicInteger activeApi = new AtomicInteger();
    private final AtomicInteger activeOther = new AtomicInteger();

    public HttpMetricsFilter(final MeterRegistry registry) {
        this.registry = registry;
        Gauge.builder("platform.http.active.requests", activeApi, AtomicInteger::get).tag("route", API_ROUTE).register(registry);
        Gauge.builder("platform.http.active.requests", activeOther, AtomicInteger::get).tag("route", UNMATCHED).register(registry);
    }

    static String statusClass(final int status) {
        return status >= 500 ? "5xx" : status >= 400 ? "4xx" : "2xx"; // the Standard: 1xx to 3xx count as 2xx
    }

    static String errorClass(final int status) {
        if (status >= 500) {
            return "server_error";
        }
        return status >= 400 ? "client_error" : "success";
    }

    @Override
    protected void doFilterInternal(final HttpServletRequest req, final HttpServletResponse res, final FilterChain chain)
            throws ServletException, IOException {
        String route = API_ROUTE.equals(req.getRequestURI()) ? API_ROUTE : UNMATCHED;
        AtomicInteger active = API_ROUTE.equals(route) ? activeApi : activeOther;
        String method = "POST".equals(req.getMethod()) || "GET".equals(req.getMethod()) ? req.getMethod() : "OTHER";
        CountingResponse counted = new CountingResponse(res);
        long t0 = System.nanoTime();
        active.incrementAndGet();
        boolean escaped = true;
        try {
            chain.doFilter(req, counted);
            escaped = false;
        } finally {
            active.decrementAndGet();
            int status = escaped ? 500 : res.getStatus();
            if (escaped) {
                Counter.builder("platform.http.panics").tag("method", method).tag("route", route).register(registry).increment();
            }
            String sc = statusClass(status);
            String ec = errorClass(status);
            Counter.builder("platform.http.requests").tag("method", method).tag("route", route).tag("status_class", sc)
                    .tag("error_class", ec).register(registry).increment();
            Timer.builder("platform.http.request.duration").tag("method", method).tag("route", route).tag("status_class", sc)
                    .tag("error_class", ec).serviceLevelObjectives(Buckets.durations(Buckets.requestDuration())).register(registry)
                    .record(Duration.ofNanos(System.nanoTime() - t0));
            if (req.getContentLengthLong() >= 0) {
                size("platform.http.request.size", method, route, sc, ec).record(req.getContentLengthLong());
            }
            size("platform.http.response.size", method, route, sc, ec).record(counted.written);
        }
    }

    private DistributionSummary size(final String name, final String method, final String route, final String sc, final String ec) {
        return DistributionSummary.builder(name).baseUnit("bytes").tag("method", method).tag("route", route).tag("status_class", sc)
                .tag("error_class", ec).serviceLevelObjectives(Buckets.payloadSize()).register(registry);
    }

    /** Counts bytes on their way out; copies nothing. */
    private static final class CountingResponse extends HttpServletResponseWrapper {
        private long written;
        private ServletOutputStream stream;

        CountingResponse(final HttpServletResponse r) {
            super(r);
        }

        @Override
        public ServletOutputStream getOutputStream() throws IOException {
            if (stream == null) {
                ServletOutputStream d = super.getOutputStream();
                stream = new ServletOutputStream() {
                    @Override
                    public boolean isReady() {
                        return d.isReady();
                    }

                    @Override
                    public void setWriteListener(final WriteListener l) {
                        d.setWriteListener(l);
                    }

                    @Override
                    public void write(final int b) throws IOException {
                        written++;
                        d.write(b);
                    }

                    @Override
                    public void write(final byte[] b, final int off, final int len) throws IOException {
                        written += len;
                        d.write(b, off, len);
                    }

                    @Override
                    public void flush() throws IOException {
                        d.flush();
                    }

                    @Override
                    public void close() throws IOException {
                        d.close();
                    }
                };
            }
            return stream;
        }
    }
}
