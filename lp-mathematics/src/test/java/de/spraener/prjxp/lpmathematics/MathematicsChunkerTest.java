package de.spraener.prjxp.lpmathematics;

import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MathematicsChunkerTest {

    private final MathematicsChunker chunker = new MathematicsChunker();

    private List<PxChunk> chunk(File file) {
        return chunker.chunk(file).toList();
    }

    private static File fixture(String name) {
        try {
            return new File(MathematicsChunkerTest.class.getResource("/fixtures/" + name).toURI());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String content(File file) throws IOException {
        return Files.readString(file.toPath(), StandardCharsets.UTF_8);
    }

    private static PxChunk partWith(List<PxChunk> chunks, String needle) {
        return chunks.stream()
                .filter(c -> c.getContent().contains(needle))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no part contains: " + needle));
    }

    // ---- structure ----

    @Test
    void breaksBeforeAStructuralMarker() {
        File tex = fixture("analysis.tex");
        List<PxChunk> chunks = chunk(tex);

        PxChunk theorem = partWith(chunks, "Satz 4.2 (Mittelwertsatz)");
        assertThat(chunker.isMarkerLine(theorem.getContent().stripLeading().lines().findFirst().orElse("")))
                .as("the Satz starts its own part").isTrue();
    }

    @Test
    void keepsAProofWithItsStatement() {
        File tex = fixture("analysis.tex");
        List<PxChunk> chunks = chunk(tex);

        PxChunk withStatement = partWith(chunks, "Satz 4.2 (Mittelwertsatz)");

        assertThat(withStatement.getContent()).contains("Beweis.");
        assertThat(withStatement.getContent()).contains("q.e.d.");
    }

    @Test
    void neverSplitsADisplayMathBlock() throws IOException {
        File tex = fixture("analysis.tex");
        List<PxChunk> chunks = chunk(tex);

        for (PxChunk chunk : chunks) {
            String c = chunk.getContent();
            long fences = c.lines().filter(l -> l.strip().equals("$$")).count();
            assertThat(fences % 2)
                    .as("part %d has an unbalanced $$ block:%n%s", chunk.getPart(), c)
                    .isZero();
        }
    }

    @Test
    void largeDisplayMathBecomesItsOwnPart() throws IOException {
        File tex = fixture("displaymath.tex");
        List<PxChunk> chunks = chunk(tex);

        PxChunk withFormel = partWith(chunks, "\\begin{align}");
        assertThat(withFormel.getContent()).contains("\\end{align}");
        assertThat(withFormel.getContent().length())
                .as("the block is kept whole even if it exceeds the hard cap")
                .isGreaterThan(chunker.getChunkSize());
    }

    // ---- metadata ----

    @Test
    void setsKindPerPart() {
        File tex = fixture("analysis.tex");
        List<PxChunk> chunks = chunk(tex);

        assertThat(partWith(chunks, "Satz 4.2 (Mittelwertsatz)").getMetadata())
                .containsEntry(MathematicsChunker.KIND, "satz");
        assertThat(partWith(chunks, "Definition 4.1").getMetadata())
                .containsEntry(MathematicsChunker.KIND, "definition");
        assertThat(partWith(chunks, "Korollar 4.3").getMetadata())
                .containsEntry(MathematicsChunker.KIND, "korollar");
    }

    @Test
    void marksProofParts() {
        File tex = fixture("analysis.tex");
        List<PxChunk> chunks = chunk(tex);

        assertThat(chunker.isProofMarkerLine("Beweis. Wir betrachten")).isTrue();
        assertThat(partWith(chunks, "Beweis.").getMetadata())
                .containsEntry(MathematicsChunker.KIND, "satz");
    }

    /**
     * A proof normally stays with its statement. When the hard cap forces a split, the proof
     * part must still carry the theorem's number - otherwise the reader (and the retriever)
     * sees a proof that belongs to nothing.
     */
    @Test
    void proofPartInheritsTheoremIdWhenTheHardCapSplits() throws IOException {
        MathematicsChunker small = new MathematicsChunker(300, 100);
        File tex = fixture("analysis.tex");

        List<PxChunk> chunks = small.chunk(tex).toList();
        String satzId = partWith(chunks, "Satz 4.2").getMetadata().get(MathematicsChunker.THEOREM_ID);

        assertThat(satzId).isEqualTo("4.2");
        assertThat(chunks).anySatisfy(c -> assertThat(c.getMetadata())
                .containsEntry(MathematicsChunker.THEOREM_ID, "4.2"));
        assertThat(String.join("", chunks.stream().map(PxChunk::getContent).toList()))
                .isEqualTo(content(tex));
    }

    @Test
    void setsTheoremIdAndInheritsItForProofs() {
        File tex = fixture("analysis.tex");
        List<PxChunk> chunks = chunk(tex);

        assertThat(partWith(chunks, "Satz 4.2 (Mittelwertsatz)").getMetadata())
                .containsEntry(MathematicsChunker.THEOREM_ID, "4.2");
        assertThat(partWith(chunks, "Definition 4.1").getMetadata())
                .containsEntry(MathematicsChunker.THEOREM_ID, "4.1");
    }

    // ---- invariants ----

    @Test
    void keepsPartsLosslessAndContiguous() throws IOException {
        for (String name : List.of("analysis.tex", "plain.md", "displaymath.tex")) {
            File file = fixture(name);
            String original = content(file);

            List<PxChunk> chunks = chunk(file);
            String recombined = String.join("", chunks.stream().map(PxChunk::getContent).toList());

            assertThat(recombined).as("%s: recombination must be lossless", name).isEqualTo(original);

            int expectedNextLine = 1;
            for (PxChunk chunk : chunks) {
                int from = Integer.parseInt(chunk.getFromLine());
                int to = Integer.parseInt(chunk.getToLine());
                assertThat(from).as("%s: parts are contiguous", name).isEqualTo(expectedNextLine);
                assertThat(to).isGreaterThanOrEqualTo(from);
                expectedNextLine = to + 1;
            }
        }
    }

    @Test
    void numbersPartsAndSetsTotal() {
        File tex = fixture("analysis.tex");
        List<PxChunk> chunks = chunk(tex);

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).extracting(PxChunk::getPart).containsExactlyElementsOf(
                java.util.stream.IntStream.range(0, chunks.size()).boxed().toList());
        assertThat(chunks).allSatisfy(c -> assertThat(c.getTotal()).isEqualTo(chunks.size()));
        assertThat(chunks).extracting(PxChunk::getId).containsOnly(tex.getAbsolutePath() + ":math");
        assertThat(chunks).allSatisfy(c -> assertThat(c.getMimeType())
                .isEqualTo(MathematicsLanguagePack.MIME));
    }

    /**
     * Regression from the first real corpus: textbooks write "Nach Satz 1.2 existiert ..."
     * mid-paragraph. A marker word at the start of a <em>line</em> is not a statement - only
     * at the start of a <em>paragraph</em>. Breaking there split a proof in half.
     */
    @Test
    void doesNotBreakAtACrossReferenceInsideAParagraph(@TempDir Path dir) throws IOException {
        Path tex = dir.resolve("querverweis.tex");
        Files.writeString(tex, "Satz 2.2 (ZWS) Sei $f$ stetig.\n\n"
                + "Beweis. Wir definieren die Menge\n\n"
                + "$$\nM = \\{x : f(x) < 0\\}.\n$$\n\n"
                + "M ist nichtleer und beschraenkt. Nach\n"
                + "Satz 1.2 existiert $c = \\sup M$. Daraus folgt die Behauptung. q.e.d.\n");

        List<PxChunk> chunks = chunker.chunk(tex.toFile()).toList();
        PxChunk proofPart = partWith(chunks, "Beweis.");

        assertThat(proofPart.getContent()).contains("Satz 1.2 existiert");
        assertThat(proofPart.getContent()).contains("q.e.d.");
    }

    @Test
    void plainTextBreaksAtParagraphs() {
        File md = fixture("plain.md");
        List<PxChunk> chunks = chunk(md);

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).allSatisfy(c ->
                assertThat(c.getMetadata()).containsEntry(MathematicsChunker.KIND, "text"));
    }

    // ---- hardening ----

    @Test
    void emptyFileYieldsNoChunks(@TempDir Path dir) throws IOException {
        File empty = dir.resolve("empty.tex").toFile();
        Files.writeString(empty.toPath(), "");

        assertThat(chunk(empty)).isEmpty();
    }

    @Test
    void binaryFileIsSkipped(@TempDir Path dir) throws IOException {
        File bin = dir.resolve("binary.tex").toFile();
        Files.write(bin.toPath(), new byte[]{0x00, 0x01, 0x02, 0x00, 0x41});

        assertThat(chunk(bin)).isEmpty();
    }

    @Test
    void crlfContentStaysIntact(@TempDir Path dir) throws IOException {
        File crlf = dir.resolve("crlf.tex").toFile();
        Files.writeString(crlf.toPath(), "Satz 1.1 Test\r\nBeweis. Trivial.\r\n\r\nKorollar 1.2 Folgt.\r\n");

        List<PxChunk> chunks = chunk(crlf);

        assertThat(String.join("", chunks.stream().map(PxChunk::getContent).toList()))
                .isEqualTo(Files.readString(crlf.toPath()));
        assertThat(chunks).allSatisfy(c -> assertThat(c.getContent()).isNotEmpty());
    }

    // ---- matching ----

    @Test
    void matchesTexFiles() {
        assertThat(chunker.matches(new File("a.tex"))).isTrue();
        assertThat(chunker.matches(new File("A.TEX"))).isTrue();
        assertThat(chunker.matches(new File("a.md"))).isFalse();
        assertThat(chunker.matches(new File("a.java"))).isFalse();
    }
}
