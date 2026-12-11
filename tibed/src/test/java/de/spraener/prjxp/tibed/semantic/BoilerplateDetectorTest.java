package de.spraener.prjxp.tibed.semantic;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.lucene.VectorChunk;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BoilerplateDetectorTest {

    private final BoilerplateDetector detector = new BoilerplateDetector();

    @Test
    void identicalTextInThreeFilesIsExcluded() {
        List<VectorChunk> input = List.of(
                chunk("a", "a.md", "shared preamble"),
                chunk("b", "b.md", "shared preamble"),
                chunk("c", "c.md", "shared preamble"),
                chunk("d", "d.md", "unique text"));

        BoilerplateDetector.Result result = detector.filter(input, 3);

        assertThat(result.graphInput()).extracting(VectorChunk::id).containsExactly("d");
        assertThat(result.excludedChunks()).isEqualTo(3);
        assertThat(result.distinctFingerprints()).isEqualTo(1);
        assertThat(result.excludedFiles()).isEqualTo(3);
    }

    @Test
    void identicalTextInTwoFilesIsKept() {
        List<VectorChunk> input = List.of(
                chunk("a", "a.md", "shared preamble"),
                chunk("b", "b.md", "shared preamble"));

        BoilerplateDetector.Result result = detector.filter(input, 3);

        assertThat(result.graphInput()).containsExactlyElementsOf(input);
        assertThat(result.excludedChunks()).isZero();
        assertThat(result.distinctFingerprints()).isZero();
        assertThat(result.excludedFiles()).isZero();
    }

    @Test
    void whitespaceAndLineBreakDifferencesYieldTheSameFingerprint() {
        List<VectorChunk> input = List.of(
                chunk("a", "a.md", ".. |virtual| replace::\n   some text\n   more"),
                chunk("b", "b.md", ".. |virtual| replace::   some text   more"),
                chunk("c", "c.md", "  ..   |virtual|  replace::\n\n  some text  more  "));

        BoilerplateDetector.Result result = detector.filter(input, 3);

        assertThat(result.excludedChunks()).isEqualTo(3);
        assertThat(result.distinctFingerprints()).isEqualTo(1);
        assertThat(result.excludedFiles()).isEqualTo(3);
    }

    @Test
    void zeroMinFilesDisablesSuppression() {
        List<VectorChunk> input = List.of(
                chunk("a", "a.md", "shared preamble"),
                chunk("b", "b.md", "shared preamble"),
                chunk("c", "c.md", "shared preamble"));

        BoilerplateDetector.Result result = detector.filter(input, 0);

        assertThat(result.graphInput()).containsExactlyElementsOf(input);
        assertThat(result.excludedChunks()).isZero();
        assertThat(result.distinctFingerprints()).isZero();
        assertThat(result.excludedFiles()).isZero();
    }

    @Test
    void blankContentIsNeverSuppressedNorCounted() {
        List<VectorChunk> input = List.of(
                chunk("a", "a.md", null),
                chunk("b", "b.md", "   \n\t  "),
                chunk("c", "c.md", ""),
                chunk("d", "d.md", "real content"));

        BoilerplateDetector.Result result = detector.filter(input, 3);

        assertThat(result.graphInput()).containsExactlyElementsOf(input);
        assertThat(result.excludedChunks()).isZero();
    }

    @Test
    void missingFileNameCountsAsOneUnknownFileAndCannotTriggerAlone() {
        List<VectorChunk> input = List.of(
                chunk("a", null, "shared preamble"),
                chunk("b", null, "shared preamble"),
                chunk("c", null, "shared preamble"));

        BoilerplateDetector.Result result = detector.filter(input, 3);

        assertThat(result.graphInput()).containsExactlyElementsOf(input);
        assertThat(result.excludedChunks()).isZero();
    }

    @Test
    void originalOrderIsPreserved() {
        List<VectorChunk> input = List.of(
                chunk("keep-1", "k1.md", "one"),
                chunk("boiler-1", "b1.md", "shared preamble"),
                chunk("keep-2", "k2.md", "two"),
                chunk("boiler-2", "b2.md", "shared preamble"),
                chunk("boiler-3", "b3.md", "shared preamble"),
                chunk("keep-3", "k3.md", "three"));

        BoilerplateDetector.Result result = detector.filter(input, 3);

        assertThat(result.graphInput()).extracting(VectorChunk::id)
                .containsExactly("keep-1", "keep-2", "keep-3");
        assertThat(result.excludedChunks()).isEqualTo(3);
        assertThat(result.distinctFingerprints()).isEqualTo(1);
        assertThat(result.excludedFiles()).isEqualTo(3);
    }

    @Test
    void multipleBoilerplateGroupsAreReportedSeparately() {
        List<VectorChunk> input = List.of(
                chunk("a1", "a1.md", "preamble one"),
                chunk("a2", "a2.md", "preamble one"),
                chunk("a3", "a3.md", "preamble one"),
                chunk("h1", "h1.md", "generated header"),
                chunk("h2", "h2.md", "generated header"),
                chunk("h3", "h3.md", "generated header"),
                chunk("u1", "u1.md", "unique one"),
                chunk("u2", "u2.md", "unique two"));

        BoilerplateDetector.Result result = detector.filter(input, 3);

        assertThat(result.graphInput()).extracting(VectorChunk::id)
                .containsExactly("u1", "u2");
        assertThat(result.excludedChunks()).isEqualTo(6);
        assertThat(result.distinctFingerprints()).isEqualTo(2);
        assertThat(result.excludedFiles()).isEqualTo(6);
    }

    @Test
    void singleFileTriggersWhenMinFilesIsOne() {
        List<VectorChunk> input = List.of(
                chunk("a", "a.md", "some text"),
                chunk("b", "b.md", "other text"));

        BoilerplateDetector.Result result = detector.filter(input, 1);

        assertThat(result.graphInput()).isEmpty();
        assertThat(result.excludedChunks()).isEqualTo(2);
        assertThat(result.distinctFingerprints()).isEqualTo(2);
        assertThat(result.excludedFiles()).isEqualTo(2);
    }

    private static VectorChunk chunk(String id, String file, String content) {
        Map<String, String> metadata = new HashMap<>();
        if (file != null) {
            metadata.put(PxChunk.PXCHUNK_FILE, file);
        }
        return new VectorChunk(VectorChunk.nodeIdFor("p", id, 0), id, "p", 0,
                new float[]{1f, 0f, 0f}, content, metadata);
    }
}
