package ae.bcbpsolutions.platform.augmenter.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ae.bcbpsolutions.platform.augmenter.testsupport.BtFactory;
import ae.bcbpsolutions.platform.augmenter.testsupport.Env;
import ae.bcbpsolutions.platform.augmenter.testsupport.PkiServer;
import ae.bcbpsolutions.platform.augmenter.testsupport.TestPki;
import com.github.dockerjava.api.model.AccessMode;
import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Volume;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * End to end against the built image, black box over HTTP (LLD 15, platform-sealing LLD 14.2 for the stack it mirrors).
 * The image runs the way the pod does: non-root, read-only root filesystem, no capabilities, only an in-memory /tmp. The
 * test PKI (OCSP, CRL) runs in this JVM and the container reaches it through the Testcontainers host bridge. The B-T
 * input is signed here with the same fixtures as the integration tests.
 *
 * <p>Run with {@code ./mvnw -Pe2e test}; it needs Docker and the image {@code platform-pades-augmenter:dev}
 * (or {@code -Daugmenter.image=...}). It skips, with the reason, when either is missing.
 */
@Tag("e2e")
class ImageE2ETest {
    private static final String MARKER = "TENDER-SECRET-MARKER-7f3a9c";
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @TempDir
    static Path dir;
    static TestPki pki;
    static PkiServer server;
    static GenericContainer<?> aug;
    static String api;
    static String mgmt;
    static byte[] bt;
    static String cfgVolume;

    @BeforeAll
    static void start() throws Exception {
        String image = System.getProperty("augmenter.image", "platform-pades-augmenter:dev");
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is not available");
        assumeTrue(imagePresent(image), "image " + image + " is not present: docker build -t " + image + " .");
        int port = PkiServer.freePort();
        Testcontainers.exposeHostPorts(port);
        String base = "http://host.testcontainers.internal:" + port;
        pki = new TestPki(base);
        server = new PkiServer(pki, port);
        cfgVolume = configVolume(image, base);
        aug = container(image, Map.of("AUGMENTER_MAX_PDF_BYTES", "1048576"), base);
        aug.start();
        api = "http://" + aug.getHost() + ":" + aug.getMappedPort(8080);
        mgmt = "http://" + aug.getHost() + ":" + aug.getMappedPort(9090);
        bt = BtFactory.signBT(pki, BtFactory.pdf(MARKER));
    }

    @AfterAll
    static void stop() {
        if (aug != null) {
            aug.stop();
        }
        if (server != null) {
            server.stop();
        }
        if (cfgVolume != null) {
            DockerClientFactory.lazyClient().removeVolumeCmd(cfgVolume).exec();
        }
    }

    @BeforeEach
    void healthyPki() {
        server.reset();
        server.delayMillis = 0;
    }

    /**
     * The PEM files go into a named volume that the container mounts read-only at /cfg, as the Deployment mounts its
     * ConfigMaps (Docker will not copy files into the root of a read-only container).
     */
    private static String configVolume(final String image, final String base) throws Exception {
        Env.valid(dir, pki, base + "/");
        String name = "aug-e2e-cfg-" + java.util.UUID.randomUUID();
        var docker = DockerClientFactory.lazyClient();
        docker.createVolumeCmd().withName(name).exec();
        String helper = docker.createContainerCmd(image)
                .withHostConfig(HostConfig.newHostConfig().withBinds(new Bind(name, new Volume("/cfg")))).exec().getId();
        try {
            for (String f : List.of("roots.pem", "inters.pem", "pki-ca.pem")) {
                docker.copyArchiveToContainerCmd(helper).withHostResource(dir.resolve(f).toString()).withRemotePath("/cfg").exec();
            }
        } finally {
            docker.removeContainerCmd(helper).withForce(true).exec();
        }
        return name;
    }

    private static boolean imagePresent(final String image) {
        try {
            DockerClientFactory.lazyClient().inspectImageCmd(image).exec();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The image the way the Deployment runs it (LLD 14.1): read-only root, tmpfs /tmp, no capabilities. */
    private static GenericContainer<?> container(final String image, final Map<String, String> extraEnv, final String base)
            throws Exception {
        Map<String, String> env = Env.valid(dir, pki, base + "/");
        GenericContainer<?> c = new GenericContainer<>(image)
                .withExposedPorts(8080, 9090)
                .withTmpFs(Map.of("/tmp", "rw,size=64m"))
                .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withReadonlyRootfs(true).withCapDrop(Capability.ALL)
                        .withBinds(new Bind(cfgVolume, new Volume("/cfg"), AccessMode.ro)))
                .waitingFor(Wait.forHttp("/readyz").forPort(9090).withStartupTimeout(Duration.ofSeconds(120)));
        c.withEnv("OBSERVABILITY_DOMAIN", env.get("OBSERVABILITY_DOMAIN"));
        c.withEnv("APP_ENV", env.get("APP_ENV"));
        c.withEnv("OTEL_SERVICE_NAME", env.get("OTEL_SERVICE_NAME"));
        c.withEnv("OTEL_TRACES_EXPORTER", "none");
        c.withEnv("AUGMENTER_TRUST_ROOTS_FILE", "/cfg/roots.pem");
        c.withEnv("AUGMENTER_TRUST_INTERMEDIATES_FILE", "/cfg/inters.pem");
        c.withEnv("AUGMENTER_PKI_CA_FILE", "/cfg/pki-ca.pem");
        c.withEnv("AUGMENTER_PKI_URL_PREFIXES", base + "/");
        c.withEnv("AUGMENTER_PKI_ALLOW_PLAIN_HTTP", "true"); // the test PKI is served over plain http
        extraEnv.forEach(c::withEnv);
        return c;
    }

    private static HttpResponse<byte[]> post(final String url, final byte[] body, final String contentType) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url + "/v1/extend")).timeout(Duration.ofSeconds(20))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        if (contentType != null) {
            b.header("Content-Type", contentType);
        }
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static HttpResponse<byte[]> extend(final byte[] body) throws Exception {
        return post(api, body, "application/pdf");
    }

    private static String text(final HttpResponse<byte[]> r) {
        return new String(r.body(), StandardCharsets.ISO_8859_1);
    }

    private static String get(final String url) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    private static int status(final String url) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    @Test
    void successReturnsBLtWithExactlyOneAppendedUpdate() throws Exception {
        HttpResponse<byte[]> r = extend(bt);
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/pdf"));
        byte[] out = r.body();
        assertThat(Arrays.equals(bt, 0, bt.length, out, 0, bt.length)).as("signed revision untouched (AUG-P2)").isTrue();
        String update = new String(out, bt.length, out.length - bt.length, StandardCharsets.ISO_8859_1);
        assertThat(update).contains("/DSS").contains("/VRI").contains("/OCSPs").contains("/CRLs");
        assertThat(update.split("%%EOF", -1)).as("one appended update").hasSize(2);
    }

    @Test
    void revokedSignerIs422WithChainSigner() throws Exception {
        server.ocsp.put("seal", PkiServer.Ocsp.REVOKED);
        HttpResponse<byte[]> r = extend(bt);
        assertThat(r.statusCode()).isEqualTo(422);
        assertThat(text(r)).contains("\"code\":\"revoked\"").contains("\"chain\":\"signer\"");
    }

    @Test
    void revokedTsaIs422WithChainTsa() throws Exception {
        server.ocsp.put("tsa", PkiServer.Ocsp.REVOKED);
        HttpResponse<byte[]> r = extend(bt);
        assertThat(r.statusCode()).isEqualTo(422);
        assertThat(text(r)).contains("\"code\":\"revoked\"").contains("\"chain\":\"tsa\"");
    }

    @Test
    void ocspDownIs503EvidenceUnavailable() throws Exception {
        server.ocsp.put("seal", PkiServer.Ocsp.DOWN);
        HttpResponse<byte[]> r = extend(bt);
        assertThat(r.statusCode()).isEqualTo(503);
        assertThat(text(r)).contains("\"code\":\"evidence_unavailable\"");
    }

    @Test
    void staleOcspIs503EvidenceUnavailable() throws Exception {
        server.ocsp.put("tsa", PkiServer.Ocsp.STALE);
        HttpResponse<byte[]> r = extend(bt);
        assertThat(r.statusCode()).isEqualTo(503);
        assertThat(text(r)).contains("\"code\":\"evidence_unavailable\"");
    }

    @Test
    void badInputIs400AndOversizeIs413() throws Exception {
        assertThat(post(api, "not a pdf".getBytes(StandardCharsets.UTF_8), "application/pdf").statusCode()).isEqualTo(400);
        HttpResponse<byte[]> wrongType = post(api, bt, "text/plain");
        assertThat(wrongType.statusCode()).isEqualTo(400);
        assertThat(text(wrongType)).contains("\"code\":\"bad_input\"");
        HttpResponse<byte[]> big = extend(new byte[2 << 20]); // the container runs with a 1 MiB limit
        assertThat(big.statusCode()).isEqualTo(413);
        assertThat(text(big)).contains("\"code\":\"bad_input\"");
    }

    @Test
    void anAlreadyAugmentedPdfIsRefusedAsBadInput() throws Exception {
        byte[] lt = extend(bt).body();
        HttpResponse<byte[]> again = extend(lt);
        assertThat(again.statusCode()).isEqualTo(400);
        assertThat(text(again)).contains("\"code\":\"bad_input\"");
    }

    @Test
    void managementEndpointsAreOnTheManagementPortOnly() throws Exception {
        assertThat(status(mgmt + "/healthz")).isEqualTo(200);
        assertThat(status(mgmt + "/readyz")).isEqualTo(200);
        extend(bt);
        server.ocsp.put("seal", PkiServer.Ocsp.REVOKED);
        extend(bt);
        String metrics = get(mgmt + "/metrics");
        assertThat(metrics).contains("platform_pades_augment_requests_total").contains("code=\"revoked\"")
                .contains("platform_http_requests_total");
        assertThat(status(api + "/metrics")).as("metrics are not served on the API port").isEqualTo(404);
        assertThat(status(api + "/readyz")).isEqualTo(404);
    }

    @Test
    void runsNonRootOnAReadOnlyRootWithNoCapabilities() {
        var info = aug.getContainerInfo();
        assertThat(info.getHostConfig().getReadonlyRootfs()).isTrue();
        assertThat(info.getHostConfig().getCapDrop()).extracting(Capability::name).contains("ALL");
        assertThat(info.getConfig().getUser()).as("image user").isNotBlank().isNotEqualTo("root").isNotEqualTo("0");
    }

    @Test
    void noDocumentContentReachesTheContainerOutput() throws Exception {
        extend(bt);
        server.ocsp.put("tsa", PkiServer.Ocsp.REVOKED);
        extend(bt);
        extend(("%PDF-1.7\n" + MARKER + "\n").getBytes(StandardCharsets.ISO_8859_1));
        String logs = aug.getLogs();
        assertThat(logs).as("the container logs the requests").contains("request_id");
        assertThat(logs).doesNotContain(MARKER);
        assertThat(get(mgmt + "/metrics")).doesNotContain(MARKER);
    }

    @Test
    void withOneSlotAConcurrentRequestIsRefusedAsBusy() throws Exception {
        String base = "http://host.testcontainers.internal:" + server.port();
        try (GenericContainer<?> one = container(System.getProperty("augmenter.image", "platform-pades-augmenter:dev"),
                Map.of("AUGMENTER_MAX_CONCURRENT", "1", "AUGMENTER_QUEUE_WAIT", "50ms"), base)) {
            one.start();
            String url = "http://" + one.getHost() + ":" + one.getMappedPort(8080);
            assertThat(post(url, bt, "application/pdf").statusCode()).as("warm-up, cold JVM").isEqualTo(200);
            server.delayMillis = 400; // each OCSP call is slow (two per request), so the slot stays taken but the 2.5 s deadline holds
            List<CompletableFuture<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                calls.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        return post(url, bt, "application/pdf").statusCode();
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }));
            }
            List<Integer> codes = calls.stream().map(CompletableFuture::join).toList();
            assertThat(codes).as("%s", codes).contains(200, 503);
            assertThat(codes).allMatch(c -> c == 200 || c == 503);
        }
    }
}
