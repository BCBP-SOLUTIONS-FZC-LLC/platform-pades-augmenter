package ae.bcbpsolutions.platform.augmenter.contract;

import static org.assertj.core.api.Assertions.assertThat;

import ae.bcbpsolutions.platform.augmenter.extend.ExtendException;
import ae.bcbpsolutions.platform.augmenter.extend.SelfCheck;
import ae.bcbpsolutions.platform.augmenter.extend.ShapeChecker;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * LLD 15.4: mutated PDFs from the fixture corpus. The shape check may accept or throw a mapped ExtendException and the self-check
 * may return a verdict; nothing else may escape, and no input may run past a deadline. A seeded in-JVM mutation fuzzer is used
 * (Jazzer is not an approved dependency, LLD 3.1); the seed is fixed so a failure reproduces.
 */
class ShapeAndSelfCheckFuzzTest {
    private static final Path DATA = Path.of("src/test/resources/testdata");
    private static final int ROUNDS = 400;

    private static byte[] mutate(final byte[] src, final Random r) {
        byte[] b = src.clone();
        switch (r.nextInt(6)) {
            case 0 -> { // bit flips
                for (int i = 0, n = 1 + r.nextInt(8); i < n; i++) {
                    b[r.nextInt(b.length)] ^= (byte) (1 << r.nextInt(8));
                }
                return b;
            }
            case 1 -> { // truncate
                return Arrays.copyOf(b, r.nextInt(b.length));
            }
            case 2 -> { // overwrite a run with random bytes
                int at = r.nextInt(b.length);
                int len = Math.min(b.length - at, 1 + r.nextInt(64));
                byte[] junk = new byte[len];
                r.nextBytes(junk);
                System.arraycopy(junk, 0, b, at, len);
                return b;
            }
            case 3 -> { // delete a chunk
                int at = r.nextInt(b.length);
                int len = Math.min(b.length - at, 1 + r.nextInt(512));
                byte[] o = new byte[b.length - len];
                System.arraycopy(b, 0, o, 0, at);
                System.arraycopy(b, at + len, o, at, b.length - at - len);
                return o;
            }
            case 4 -> { // duplicate a chunk
                int at = r.nextInt(b.length);
                int len = Math.min(b.length - at, 1 + r.nextInt(512));
                byte[] o = new byte[b.length + len];
                System.arraycopy(b, 0, o, 0, at + len);
                System.arraycopy(b, at, o, at + len, b.length - at);
                return o;
            }
            default -> { // damage structure keywords
                String s = new String(b, java.nio.charset.StandardCharsets.ISO_8859_1);
                String[] keys = {"startxref", "%%EOF", "/ByteRange", "/Contents", "/Prev", "xref", "/DSS", "/Root"};
                String k = keys[r.nextInt(keys.length)];
                int i = s.lastIndexOf(k);
                return i < 0 ? b : (s.substring(0, i) + "X" + s.substring(i + 1)).getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
            }
        }
    }

    @Test
    void mutatedInputsOnlyEverProduceMappedOutcomes() throws Exception {
        byte[] bt = Files.readAllBytes(DATA.resolve("eudss-input-bt.pdf"));
        byte[] lt = Files.readAllBytes(DATA.resolve("eudss-augmented.pdf"));
        ShapeChecker checker = new ShapeChecker();
        Random r = new Random(20261211L);
        int accepted = 0;
        int refused = 0;
        for (int i = 0; i < ROUNDS; i++) {
            byte[] in = mutate(i % 2 == 0 ? bt : lt, r);
            long t0 = System.nanoTime();
            try {
                checker.check(in);
                accepted++;
            } catch (ExtendException e) {
                refused++;
                assertThat(e.status()).isBetween(400, 503);
            }
            assertThat(Duration.ofNanos(System.nanoTime() - t0)).as("round %d", i).isLessThan(Duration.ofSeconds(3));
            // the self-check: a mutated output against the real input, and a mutated input against the real output
            long t1 = System.nanoTime();
            SelfCheck.verify(bt, mutate(lt, r));
            SelfCheck.verify(mutate(bt, r), lt);
            assertThat(Duration.ofNanos(System.nanoTime() - t1)).as("self-check round %d", i).isLessThan(Duration.ofSeconds(1));
        }
        assertThat(accepted + refused).isEqualTo(ROUNDS);
        assertThat(refused).as("most mutations are refused, not accepted").isGreaterThan(ROUNDS / 2);
    }
}
