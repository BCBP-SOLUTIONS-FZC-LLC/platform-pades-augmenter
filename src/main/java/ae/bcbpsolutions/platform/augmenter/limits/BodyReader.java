package ae.bcbpsolutions.platform.augmenter.limits;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/** Reads a request body into memory with a hard byte cap, even when Content-Length lies, and a total time limit (LLD 5 step 2). */
public final class BodyReader {
    /** The body did not arrive in time (a client sending a few bytes at a time). */
    public static final class ReadTimeoutException extends IOException {
        private static final long serialVersionUID = 1L;

        ReadTimeoutException() {
            super("the body was not received in time");
        }
    }

    private BodyReader() {
    }

    /** @return the bytes, or null when the body is larger than {@code max} */
    public static byte[] read(final InputStream in, final long max, final long declared) throws IOException {
        return read(in, max, declared, Long.MAX_VALUE);
    }

    /**
     * @param deadlineNanos {@link System#nanoTime()} value after which the read is abandoned between reads (a single
     *                      blocking read is bounded by the server's connection timeout)
     * @return the bytes, or null when the body is larger than {@code max}
     */
    public static byte[] read(final InputStream in, final long max, final long declared, final long deadlineNanos) throws IOException {
        // An honest Content-Length gets one exact buffer, with no growth copies.
        int initial = declared > 0 && declared <= max ? (int) declared : (int) Math.min(Math.max(declared, 8192), Math.min(max, 1 << 20));
        byte[] buf = new byte[initial];
        int len = 0;
        while (true) {
            if (deadlineNanos != Long.MAX_VALUE && System.nanoTime() - deadlineNanos > 0) {
                throw new ReadTimeoutException();
            }
            if (len == buf.length) {
                int b = in.read();
                if (b < 0) {
                    return buf;
                }
                if (len >= max) {
                    return null;
                }
                buf = Arrays.copyOf(buf, (int) Math.min((long) buf.length * 2, max));
                buf[len++] = (byte) b;
                continue;
            }
            int n = in.read(buf, len, buf.length - len);
            if (n < 0) {
                return len == buf.length ? buf : Arrays.copyOf(buf, len);
            }
            len += n;
        }
    }
}
