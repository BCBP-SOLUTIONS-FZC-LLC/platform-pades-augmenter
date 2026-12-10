package ae.bcbpsolutions.platform.augmenter.limits;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/** Reads a request body into memory with a hard byte cap, even when Content-Length lies (LLD 5 step 2). */
public final class BodyReader {
    private BodyReader() {
    }

    /** @return the bytes, or null when the body is larger than {@code max} */
    public static byte[] read(final InputStream in, final long max, final long declared) throws IOException {
        int initial = (int) Math.min(Math.max(declared, 8192), Math.min(max, 1 << 20));
        byte[] buf = new byte[initial];
        int len = 0;
        while (true) {
            if (len == buf.length) {
                if (len >= max) {
                    return in.read() == -1 ? buf : null;
                }
                buf = Arrays.copyOf(buf, (int) Math.min((long) buf.length * 2, max));
            }
            int n = in.read(buf, len, buf.length - len);
            if (n < 0) {
                return len == buf.length ? buf : Arrays.copyOf(buf, len);
            }
            len += n;
        }
    }
}
