package ae.bcbpsolutions.platform.augmenter.extend;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** LLD 5 step 8, AUG-P2. */
class SelfCheckTest {
    static final byte[] IN = "%PDF-1.7\nbody\nstartxref\n9\n%%EOF\n".getBytes(StandardCharsets.ISO_8859_1);

    static byte[] plus(final byte[] in, final String tail) {
        byte[] t = tail.getBytes(StandardCharsets.ISO_8859_1);
        byte[] out = Arrays.copyOf(in, in.length + t.length);
        System.arraycopy(t, 0, out, in.length, t.length);
        return out;
    }

    @Test
    void acceptsExactlyOneIncrementalUpdate() {
        assertThat(SelfCheck.verify(IN, plus(IN, "1 0 obj\n<<>>\nendobj\nxref\n0 1\ntrailer\n<<>>\nstartxref\n99\n%%EOF\n"))).isNull();
    }

    @Test
    void refusesAChangedInputRevision() {
        byte[] out = plus(IN, "x\nstartxref\n1\n%%EOF");
        out[3] ^= 1;
        assertThat(SelfCheck.verify(IN, out)).contains("byte prefix");
    }

    @Test
    void refusesTwoAppendedUpdates() {
        assertThat(SelfCheck.verify(IN, plus(IN, "a\nstartxref\n1\n%%EOF\nb\nstartxref\n2\n%%EOF\n"))).contains("exactly one");
    }

    @Test
    void refusesNoUpdateOrAnUpdateWithoutXref() {
        assertThat(SelfCheck.verify(IN, IN)).contains("not longer");
        assertThat(SelfCheck.verify(IN, plus(IN, "junk"))).contains("exactly one");
        assertThat(SelfCheck.verify(IN, Arrays.copyOf(IN, IN.length - 1))).contains("not longer");
    }

    @Test
    void refusesOutputNotEndingInEof() {
        assertThat(SelfCheck.verify(IN, plus(IN, "a\nstartxref\n1\n%%EOF\ntrailing"))).contains("end with");
    }

    @Test
    void refusesGrowthBeyondOneMiB() {
        byte[] big = new byte[(int) SelfCheck.MAX_GROWTH + 100];
        Arrays.fill(big, (byte) ' ');
        byte[] out = plus(IN, new String(big, StandardCharsets.ISO_8859_1) + "\nstartxref\n1\n%%EOF");
        assertThat(SelfCheck.verify(IN, out)).contains("larger");
    }
}
