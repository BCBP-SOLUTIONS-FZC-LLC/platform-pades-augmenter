package ae.bcbpsolutions.platform.augmenter.dataprobe;

import static java.nio.file.StandardWatchEventKinds.ENTRY_CREATE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * LLD 11, rule 4 and 15.1: the service writes no files. A child JVM runs every path (success, revoked, unknown,
 * not a PDF, 6 MiB body through the controller) with {@code java.io.tmpdir} and the working directory set to empty
 * directories that are watched for any creation, so a file that is created and deleted at once is still seen.
 * Needs inotify, so it runs on Linux (CI, and the Docker build used locally).
 */
class NoTempFilesTest {
    @TempDir
    Path root;
    Path tmp;
    Path cwd;
    Path stackDir;

    @BeforeEach
    void dirs() throws Exception {
        assumeTrue(System.getProperty("os.name").toLowerCase().contains("linux"), "the watcher needs inotify");
        tmp = Files.createDirectory(root.resolve("tmp"));
        cwd = Files.createDirectory(root.resolve("cwd"));
        stackDir = Files.createDirectory(root.resolve("fixtures")); // the test PKI is written here, outside the watched dirs
    }

    private List<String> createdWhile(final String... probeArgs) throws Exception {
        List<String> created = new ArrayList<>();
        try (WatchService ws = root.getFileSystem().newWatchService()) {
            tmp.register(ws, ENTRY_CREATE);
            cwd.register(ws, ENTRY_CREATE);
            ChildJvm.Result r = ChildJvm.run(cwd, List.of("-Djava.io.tmpdir=" + tmp), probeArgs);
            assertThat(r.exit()).as(r.output()).isZero();
            WatchKey key;
            while ((key = ws.poll(500, TimeUnit.MILLISECONDS)) != null) {
                for (WatchEvent<?> e : key.pollEvents()) {
                    created.add(key.watchable() + "/" + e.context());
                }
                key.reset();
            }
        }
        return created;
    }

    @Test
    void theWatcherSeesATempFile() throws Exception {
        assertThat(createdWhile("control")).as("positive control").isNotEmpty();
    }

    @Test
    void everyPathWritesNoFile() throws Exception {
        assertThat(createdWhile("extend", stackDir.toString())).as("files created in tmpdir or the working directory").isEmpty();
        try (Stream<Path> left = Files.list(tmp)) {
            assertThat(left).isEmpty();
        }
        try (Stream<Path> left = Files.list(cwd)) {
            assertThat(left).isEmpty();
        }
    }
}
