package ae.bcbpsolutions.platform.augmenter.dataprobe;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Starts {@link DataHandlingProbe} in a separate JVM with the given JVM flags and directories. Test code only. */
final class ChildJvm {
    /** Exit code and combined output of a finished child. */
    record Result(int exit, String output) {
    }

    private ChildJvm() {
    }

    static Result run(final Path workingDir, final List<String> jvmFlags, final String... probeArgs) throws IOException, InterruptedException {
        String java = ProcessHandle.current().info().command().orElse("java");
        List<String> cmd = new ArrayList<>(List.of(java));
        cmd.addAll(jvmFlags);
        cmd.addAll(List.of("-cp", System.getProperty("java.class.path"), DataHandlingProbe.class.getName()));
        cmd.addAll(List.of(probeArgs));
        Path log = Files.createTempFile(workingDir.getParent() == null ? workingDir : workingDir.getParent(), "child", ".log");
        Process p = new ProcessBuilder(cmd).directory(workingDir.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if (!p.waitFor(120, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IllegalStateException("child JVM timed out: " + Files.readString(log));
        }
        return new Result(p.exitValue(), Files.readString(log, StandardCharsets.UTF_8));
    }
}
