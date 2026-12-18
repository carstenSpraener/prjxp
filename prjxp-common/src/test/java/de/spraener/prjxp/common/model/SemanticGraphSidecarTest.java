package de.spraener.prjxp.common.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SemanticGraphSidecarTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void roundTripsAllFields() throws Exception {
        SemanticGraphSidecar sidecar = new SemanticGraphSidecar(
                "model", 0.5, 0.85, 20, true, 100, 3, 42, "2026-01-01T00:00:00Z");

        SemanticGraphSidecar read = objectMapper.readValue(
                objectMapper.writeValueAsString(sidecar), SemanticGraphSidecar.class);

        assertThat(read).isEqualTo(sidecar);
    }

    @Test
    void olderSidecarWithoutBoilerplateFieldsDeserializesWithZeroDefaults() throws Exception {
        String legacyJson = """
                {
                  "model" : "model",
                  "gamma" : 0.5,
                  "threshold" : 0.85,
                  "k" : 20,
                  "mutual" : true,
                  "chunkCount" : 100,
                  "timestamp" : "2026-01-01T00:00:00Z"
                }
                """;

        SemanticGraphSidecar read = objectMapper.readValue(legacyJson, SemanticGraphSidecar.class);

        assertThat(read.model()).isEqualTo("model");
        assertThat(read.gamma()).isEqualTo(0.5);
        assertThat(read.chunkCount()).isEqualTo(100);
        assertThat(read.timestamp()).isEqualTo("2026-01-01T00:00:00Z");
        assertThat(read.boilerplateMinFiles()).isZero();
        assertThat(read.boilerplateExcluded()).isZero();
    }
}
