package ae.bcbpsolutions.platform.augmenter.dataprobe;

import ae.bcbpsolutions.platform.augmenter.api.ExtendController;
import ae.bcbpsolutions.platform.augmenter.extend.ExtendService;
import ae.bcbpsolutions.platform.augmenter.limits.ConcurrencyGate;
import ae.bcbpsolutions.platform.augmenter.observability.AugmentMetrics;
import ae.bcbpsolutions.platform.augmenter.testsupport.BtFactory;
import ae.bcbpsolutions.platform.augmenter.testsupport.PkiServer;
import ae.bcbpsolutions.platform.augmenter.testsupport.Stack;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import com.sun.management.HotSpotDiagnosticMXBean;

/**
 * Child-JVM entry points for the data-handling tests (LLD 11): the parent starts this class with its own
 * {@code java.io.tmpdir} and working directory and then looks at what appeared there. Test code only.
 */
public final class DataHandlingProbe {
    private DataHandlingProbe() {
    }

    /**
     * Modes: {@code extend <stackDir>} runs the success and failure paths of the service and the controller;
     * {@code control} deliberately creates a temp file (proves the watcher sees one); {@code options} prints the VM
     * options that matter; {@code oom} allocates until the heap is exhausted.
     */
    public static void main(final String[] args) throws Exception {
        try {
            switch (args[0]) {
                case "extend" -> extend(Path.of(args[1]));
                case "control" -> Files.deleteIfExists(Files.createTempFile("probe", ".tmp"));
                case "options" -> options();
                case "oom" -> oom();
                default -> throw new IllegalArgumentException(args[0]);
            }
        } catch (Throwable t) {
            t.printStackTrace();
            System.exit(1);
        }
        System.exit(0); // the test fixtures leave worker threads behind; the exit code is the verdict
    }

    private static void extend(final Path dir) throws Exception {
        try (Stack stack = new Stack(dir)) {
            byte[] bt = BtFactory.signBT(stack.pki, BtFactory.pdf("TENDER-SECRET-MARKER-7f3a9c"));
            ExtendService svc = stack.service();
            check(svc.extend(bt).length > bt.length, "success path");
            for (PkiServer.Ocsp fault : List.of(PkiServer.Ocsp.REVOKED, PkiServer.Ocsp.UNKNOWN)) {
                stack.server.ocsp.put("seal", fault);
                expectFailure(svc, bt);
                stack.server.ocsp.put("seal", PkiServer.Ocsp.GOOD);
            }
            expectFailure(svc, "not a pdf".getBytes());

            ConcurrencyGate gate = new ConcurrencyGate(2, Duration.ofMillis(50));
            MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new ExtendController(svc, gate, new AugmentMetrics(new SimpleMeterRegistry(), gate), 8L << 20)).build();
            byte[] big = new byte[6 << 20]; // a large body must not be spooled to disk either
            System.arraycopy(bt, 0, big, 0, bt.length);
            List<Integer> statuses = new ArrayList<>();
            for (byte[] body : List.of(bt, big, "nope".getBytes())) {
                statuses.add(mvc.perform(MockMvcRequestBuilders.post("/v1/extend").contentType("application/pdf").content(body))
                        .andReturn().getResponse().getStatus());
            }
            check(statuses.get(0) == 200, "controller success " + statuses);
        }
    }

    private static void expectFailure(final ExtendService svc, final byte[] in) {
        try {
            svc.extend(in);
        } catch (RuntimeException expected) {
            return;
        }
        throw new AssertionError("expected a failure");
    }

    private static void check(final boolean ok, final String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    private static void options() {
        HotSpotDiagnosticMXBean bean = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        for (String name : List.of("HeapDumpOnOutOfMemoryError", "CreateCoredumpOnCrash", "ExitOnOutOfMemoryError")) {
            System.out.println(name + "=" + bean.getVMOption(name).getValue());
        }
    }

    private static void oom() {
        List<byte[]> hog = new ArrayList<>();
        while (true) {
            hog.add(new byte[1 << 20]);
        }
    }
}
