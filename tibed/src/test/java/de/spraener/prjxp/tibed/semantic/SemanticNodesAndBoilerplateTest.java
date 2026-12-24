package de.spraener.prjxp.tibed.semantic;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.lucene.VectorChunk;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SemanticNodesAndBoilerplateTest {

    @Test
    void nodeTableKeepsFirstSeenOrderAndSkipsDuplicates() {
        SemanticNodes nodes = SemanticNodes.builder()
                .add("n1", "file#a", true)
                .add("n2", "file#b", false)
                .add("n1", "file#a", true)
                .add(" ", "file#c", true)
                .build();

        assertThat(nodes.size()).isEqualTo(2);
        assertThat(nodes.nodeId(0)).isEqualTo("n1");
        assertThat(nodes.nodeId(1)).isEqualTo("n2");
        assertThat(nodes.unitId(1)).isEqualTo("file#b");
        assertThat(nodes.isDoc(0)).isTrue();
        assertThat(nodes.isDoc(1)).isFalse();
        assertThat(nodes.indexOf("n2")).isEqualTo(1);
        assertThat(nodes.indexOf("missing")).isNull();
    }

    @Test
    void boilerplateNeedsTheConfiguredNumberOfDistinctFiles() {
        BoilerplateIndex index = BoilerplateIndex.create(2);
        index.add("shared text", "a.md");
        index.add("shared text", "b.md");
        index.add("unique text", "c.md");

        assertThat(index.isBoilerplate("shared text")).isTrue();
        assertThat(index.isBoilerplate("unique text")).isFalse();
        assertThat(index.distinctFingerprints()).isEqualTo(1);
        assertThat(index.excludedFiles()).isEqualTo(2);
    }

    @Test
    void boilerplateCountsAFingerprintOncePerFile() {
        BoilerplateIndex index = BoilerplateIndex.create(2);
        index.add("same", "a.md");
        index.add("same", "a.md");

        assertThat(index.isEmpty()).isTrue();
    }

    @Test
    void chunksWithoutAFileShareOneBucketAndNeverQualify() {
        BoilerplateIndex index = BoilerplateIndex.create(2);
        index.add("same", null);
        index.add("same", "  ");

        assertThat(index.isEmpty()).isTrue();
    }

    @Test
    void blankContentIsNeverBoilerplate() {
        BoilerplateIndex index = BoilerplateIndex.create(1);
        index.add("   ", "a.md");
        index.add(null, "b.md");

        assertThat(index.isEmpty()).isTrue();
        assertThat(index.isBoilerplate("")).isFalse();
        assertThat(index.isBoilerplate(null)).isFalse();
    }

    @Test
    void zeroMinFilesDisablesTheSuppression() {
        BoilerplateIndex index = BoilerplateIndex.create(0);
        index.add("same", "a.md");
        index.add("same", "b.md");

        assertThat(index.isEmpty()).isTrue();
        assertThat(index.isBoilerplate("same")).isFalse();
    }

    @Test
    void fingerprintIsWhitespaceInsensitive() {
        assertThat(BoilerplateIndex.fingerprintOf("a  b\nc"))
                .isEqualTo(BoilerplateIndex.fingerprintOf(" a b c "));
    }

    @Test
    void legacyFilterAndStreamingIndexAgree() {
        List<VectorChunk> input = List.of(
                chunk("n1", "a.md", "shared"),
                chunk("n2", "b.md", "shared"),
                chunk("n3", "c.md", "unique"));

        BoilerplateDetector detector = new BoilerplateDetector();
        BoilerplateDetector.Result filtered = detector.filter(input, 2);

        BoilerplateIndex streaming = detector.index(2);
        for (VectorChunk chunk : input) {
            streaming.add(chunk.content(), chunk.metadata().get(PxChunk.PXCHUNK_FILE));
        }

        assertThat(filtered.excludedChunks()).isEqualTo(2);
        assertThat(filtered.distinctFingerprints()).isEqualTo(streaming.distinctFingerprints());
        assertThat(filtered.excludedFiles()).isEqualTo(streaming.excludedFiles());
        assertThat(filtered.graphInput()).extracting(VectorChunk::id).containsExactly("n3");
    }

    private static VectorChunk chunk(String id, String file, String content) {
        Map<String, String> metadata = new HashMap<>();
        metadata.put(PxChunk.PXCHUNK_FILE, file);
        metadata.put(PxChunk.PXCHUNK_MIME_TYPE, "text/markdown");
        return new VectorChunk(VectorChunk.nodeIdFor("p", id, 0), id, "p", 0, null, content, metadata);
    }
}
