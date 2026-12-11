package ae.bcbpsolutions.platform.augmenter.dataprobe;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * LLD 11 and 14.1: heap and core dumps are off. The JVM flags are read from the image's own ENTRYPOINT, so the test
 * fails if someone drops one. A child JVM then runs with exactly those flags (heap size aside): it reports the
 * options it ended up with, and a deliberate out-of-memory must end the process without writing a dump.
 */
class NoDumpsTest {
    @TempDir
    Path work;

    /** The "-X..." entries of the Dockerfile ENTRYPOINT, minus the heap size (the child is small on purpose). */
    private static List<String> imageFlags() throws Exception {
        String dockerfile = Files.readString(Path.of("Dockerfile"));
        String entry = dockerfile.substring(dockerfile.indexOf("ENTRYPOINT"));
        List<String> flags = new ArrayList<>();
        Matcher m = Pattern.compile("\"(-XX:[^\"]+)\"").matcher(entry);
        while (m.find()) {
            flags.add(m.group(1));
        }
        return flags;
    }

    @Test
    void theImageDisablesBothDumpsAndExitsOnOom() throws Exception {
        assertThat(imageFlags()).contains("-XX:-HeapDumpOnOutOfMemoryError", "-XX:-CreateCoredumpOnCrash", "-XX:+ExitOnOutOfMemoryError");
    }

    @Test
    void aJvmWithTheImageFlagsHasDumpsOff() throws Exception {
        ChildJvm.Result r = ChildJvm.run(work, imageFlags(), "options");
        assertThat(r.output()).contains("HeapDumpOnOutOfMemoryError=false", "CreateCoredumpOnCrash=false", "ExitOnOutOfMemoryError=true");
    }

    @Test
    void outOfMemoryEndsTheProcessWithoutADump() throws Exception {
        Path dumps = Files.createDirectory(work.resolve("dumps"));
        List<String> flags = new ArrayList<>(imageFlags());
        flags.addAll(List.of("-Xmx48m", "-XX:HeapDumpPath=" + dumps, "-XX:ErrorFile=" + dumps.resolve("hs_err.log")));
        ChildJvm.Result r = ChildJvm.run(work, flags, "oom");
        assertThat(r.exit()).as(r.output()).isNotZero(); // ExitOnOutOfMemoryError: the JVM exits with 3
        try (Stream<Path> files = Files.list(dumps)) {
            assertThat(files).as("no .hprof or hs_err in the dump path").isEmpty();
        }
        try (Stream<Path> files = Files.list(work)) {
            assertThat(files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".hprof") || n.startsWith("core") || n.startsWith("hs_err")))
                    .isEmpty();
        }
    }
}
