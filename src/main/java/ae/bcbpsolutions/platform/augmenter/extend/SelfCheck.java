package ae.bcbpsolutions.platform.augmenter.extend;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * AUG-P2 (LLD 5 step 8): the output starts with the exact input bytes, is at most 1 MiB larger, and after them holds
 * exactly one incremental update (one startxref, one %%EOF). The full allowlist check is platform-sealing's job.
 */
public final class SelfCheck {
    /** platform-sealing WithMaxDSSSize default. */
    public static final long MAX_GROWTH = 1024L * 1024L;
    private static final byte[] STARTXREF = "startxref".getBytes(StandardCharsets.ISO_8859_1);
    private static final byte[] EOF = "%%EOF".getBytes(StandardCharsets.ISO_8859_1);

    private SelfCheck() {
    }

    /** @return null when sound, otherwise a short, content-free description of the breach */
    public static String verify(final byte[] in, final byte[] out) {
        return verify(in, out, MAX_GROWTH);
    }

    /** @param maxGrowth the most the update may add: the largest CRL the service accepts plus the rest of the DSS */
    public static String verify(final byte[] in, final byte[] out, final long maxGrowth) {
        if (out.length <= in.length) {
            return "output is not longer than the input";
        }
        if (out.length - in.length > maxGrowth) {
            return "update is larger than the allowed growth";
        }
        if (!Arrays.equals(in, 0, in.length, out, 0, in.length)) {
            return "input is not a byte prefix of the output";
        }
        if (count(out, in.length, STARTXREF) != 1 || count(out, in.length, EOF) != 1) {
            return "appended part is not exactly one incremental update";
        }
        int end = out.length;
        while (end > in.length && (out[end - 1] == '\n' || out[end - 1] == '\r' || out[end - 1] == ' ')) {
            end--;
        }
        if (end - EOF.length < in.length || !Arrays.equals(out, end - EOF.length, end, EOF, 0, EOF.length)) {
            return "output does not end with %%EOF";
        }
        return null;
    }

    private static int count(final byte[] b, final int from, final byte[] needle) {
        int n = 0;
        outer:
        for (int i = from; i <= b.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (b[i + j] != needle[j]) {
                    continue outer;
                }
            }
            n++;
            i += needle.length - 1;
        }
        return n;
    }
}
