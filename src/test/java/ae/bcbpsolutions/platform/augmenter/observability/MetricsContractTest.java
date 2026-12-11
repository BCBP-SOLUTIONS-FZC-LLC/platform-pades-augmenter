package ae.bcbpsolutions.platform.augmenter.observability;

import static org.assertj.core.api.Assertions.assertThat;

import ae.bcbpsolutions.platform.augmenter.api.ScrapeEndpoint;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;

/** LLD 12.2: the bucket presets are the Standard's, and the scrape text drops only the *_max families. */
class MetricsContractTest {
    private static double[] preset(final JsonNode presets, final String name) {
        return StreamSupport.stream(presets.get(name).spliterator(), false).mapToDouble(JsonNode::asDouble).toArray();
    }

    @Test
    void bucketsEqualThePinnedRegistryPresets() throws Exception {
        JsonNode presets = new ObjectMapper().readTree(Path.of("src/test/resources/observability/registry.json").toFile())
                .get("bucket_presets");
        assertThat(Buckets.requestDuration()).containsExactly(preset(presets, "request_duration"));
        assertThat(Buckets.payloadSize()).containsExactly(preset(presets, "payload_size"));
        assertThat(Buckets.dependencyRequest()).containsExactly(preset(presets, "dependency_request"));
    }

    @Test
    void maxFamiliesAreDroppedAndNothingElse() {
        String in = "# HELP a_seconds x\n# TYPE a_seconds histogram\na_seconds_bucket{le=\"1.0\"} 1\na_seconds_count 1\n"
                + "# HELP a_seconds_max x\n# TYPE a_seconds_max gauge\na_seconds_max{route=\"/v1/extend\"} 0.5\nb_total 3\n";
        assertThat(ScrapeEndpoint.withoutMax(in)).isEqualTo(
                "# HELP a_seconds x\n# TYPE a_seconds histogram\na_seconds_bucket{le=\"1.0\"} 1\na_seconds_count 1\nb_total 3\n");
    }
}
