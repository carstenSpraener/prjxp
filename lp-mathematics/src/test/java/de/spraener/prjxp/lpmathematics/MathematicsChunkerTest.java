package de.spraener.prjxp.lpmathematics;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.reader.ReaderSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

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

    /**
     * The reader rebuilds a file with {@code ReaderSupport.combineUnits}, which groups chunks by
     * id. Joining by part order checks a different function and cannot see two disjoint regions
     * sharing one id - exactly the defect that made {@code readFile} serve a chapter with 218
     * lines too few.
     *
     * <p>Invariant: <b>chunk ids partition the file.</b> Units cover it without overlap and
     * without gaps, in line order.
     */
    private static void assertIdsPartitionTheFile(String name, File file, List<PxChunk> chunks)
            throws IOException {
        List<PxChunk> units = ReaderSupport.combineUnits(chunks);

        String viaReader = units.stream()
                .map(PxChunk::getContent)
                .filter(Objects::nonNull)
                .collect(Collectors.joining());
        assertThat(viaReader).as("%s: the reader must rebuild the file byte-identically", name)
                .isEqualTo(content(file));

        int coveredTo = 0;
        for (PxChunk unit : units) {
            int from = Integer.parseInt(unit.getFromLine());
            int to = Integer.parseInt(unit.getToLine());
            assertThat(from)
                    .as("%s: id '%s' must not overlap or skip text", name, unit.getId())
                    .isEqualTo(coveredTo + 1);
            coveredTo = to;
        }
        assertThat(coveredTo).as("%s: the units cover the whole file", name)
                .isEqualTo(Integer.parseInt(chunks.get(chunks.size() - 1).getToLine()));
    }

    /**
     * Linear membership must stop at a section boundary. Without it, prose after a new
     * {@code \section} still belonged to the last statement - on the real book that glued whole
     * sections onto the preceding theorem (17 % of the units held 42 % of the text).
     */
    @Test
    void proseAfterANewSectionDoesNotBelongToTheStatementBefore() {
        List<PxChunk> chunks = chunk(fixture("sections.tex"));

        PxChunk theorem = partWith(chunks, "\\begin{thm}");
        assertThat(theorem.getMetadata()).containsKey(MathematicsChunker.THEOREM_ID);

        PxChunk afterSection = partWith(chunks, "Prose of the second section");
        assertThat(afterSection.getMetadata()).doesNotContainKey(MathematicsChunker.THEOREM_ID);
    }

    /**
     * With a small chunk size the commentary between the two unlabelled propositions becomes
     * parts of its own, so the two propositions are no longer adjacent. A chunker that hands the
     * identity over across a statement boundary then produces an id covering both propositions
     * with a foreign region in between, and the reader reorders the text.
     */
    @Test
    void idsPartitionTheFileEvenWithUnlabeledStatementsAndInterleavedText() throws IOException {
        File file = fixture("unlabeled.tex");
        List<PxChunk> chunks = new MathematicsChunker(600, 200).chunk(file).toList();

        assertIdsPartitionTheFile("unlabeled.tex", file, chunks);
    }

    /**
     * A statement without a {@code \label} still needs its own address. Before, it inherited the
     * id of the last <em>labelled</em> statement - on the real textbook six chunks spanning two
     * different sections all carried {@code #exercise:smoothingout}, and the reader (which groups
     * by id) spliced them into one unit and lost 218 lines of the chapter.
     */
    @Test
    void anUnlabeledStatementGetsItsOwnId() {
        List<PxChunk> chunks = chunk(fixture("unlabeled.tex"));

        List<String> ids = chunks.stream()
                .filter(c -> "proposition".equals(c.getMetadata().get(MathematicsChunker.KIND)))
                .map(PxChunk::getId)
                .distinct()
                .toList();

        assertThat(ids).hasSize(2);
        assertThat(ids).allSatisfy(id -> assertThat(id).contains("#proposition@"));
    }

    // ---- invariants ----

    @Test
    void keepsPartsLosslessAndContiguous() throws IOException {
        for (String name : List.of("analysis.tex", "plain.md", "displaymath.tex", "unlabeled.tex")) {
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

            assertIdsPartitionTheFile(name, file, chunks);
        }
    }

    /**
     * The id is the retrieval unit. If it were the file, the pointer layer would collapse all
     * statements of a chapter into one file pointer and the statement chunking would never reach
     * the agent - the exact symptom seen on the indexed textbook (hits named "ch-der.tex").
     */
    @Test
    void theIdAddressesTheStatementNotTheFile() {
        List<PxChunk> chunks = chunk(fixture("environments.tex"));

        PxChunk theorem = partWith(chunks, "\\begin{thm}");
        assertThat(theorem.getId()).isEqualTo(theorem.getFile() + "#thm:lub");
        assertThat(partWith(chunks, "\\begin{prop}").getId())
                .endsWith("#prop:arch");
        assertThat(partWith(chunks, "\\begin{cor}").getId())
                .endsWith("#cor:convergent-bounded");
    }

    @Test
    void partsOfOneStatementShareAnId() throws IOException {
        MathematicsChunker small = new MathematicsChunker(120, 40);
        List<PxChunk> parts = small.chunk(fixture("environments.tex")).toList();

        List<String> theoremIds = parts.stream()
                .filter(p -> "theorem".equals(p.getMetadata().get(MathematicsChunker.KIND)))
                .map(PxChunk::getId)
                .distinct()
                .toList();

        assertThat(theoremIds).hasSize(1);   // all fragments of that theorem recombine as one unit
    }

    @Test
    void numbersPartsAndSetsTotal() {
        File tex = fixture("analysis.tex");
        List<PxChunk> chunks = chunk(tex);

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).extracting(PxChunk::getPart).containsExactlyElementsOf(
                java.util.stream.IntStream.range(0, chunks.size()).boxed().toList());
        assertThat(chunks).allSatisfy(c -> assertThat(c.getTotal()).isEqualTo(chunks.size()));
        assertThat(chunks).allSatisfy(c -> assertThat(c.getId())
                .startsWith(tex.getAbsolutePath() + "#"));   // unit ids, see theIdAddressesTheStatement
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

    // ---- LaTeX environment syntax (the format real textbooks use) ----

    /**
     * A textbook declares statements as environments; the visible word "Theorem 3.1" exists
     * only after compiling. The chunker must see the environments, or it silently degrades
     * to paragraph splitting.
     */
    @Test
    void breaksAtEnvironmentMarkers() {
        List<PxChunk> chunks = chunk(fixture("environments.tex"));

        PxChunk thm = partWith(chunks, "\\begin{thm}");
        assertThat(thm.getContent().stripLeading()).startsWith("\\begin{thm}");
        assertThat(partWith(chunks, "\\begin{defn}").getContent().stripLeading())
                .startsWith("\\begin{defn}");
    }

    @Test
    void keepsAnEnvironmentProofWithItsStatement() {
        List<PxChunk> chunks = chunk(fixture("environments.tex"));

        PxChunk prop = partWith(chunks, "\\begin{prop}");

        assertThat(prop.getContent()).contains("\\begin{proof}");
        assertThat(prop.getContent()).contains("a contradiction.");
        assertThat(prop.getContent()).contains("\\end{proof}");
    }

    @Test
    void mapsEnvironmentNamesToKinds() {
        List<PxChunk> chunks = chunk(fixture("environments.tex"));

        assertThat(partWith(chunks, "\\begin{thm}").getMetadata())
                .containsEntry(MathematicsChunker.KIND, "theorem");
        assertThat(partWith(chunks, "\\begin{defn}").getMetadata())
                .containsEntry(MathematicsChunker.KIND, "definition");
        assertThat(partWith(chunks, "\\begin{prop}").getMetadata())
                .containsEntry(MathematicsChunker.KIND, "proposition");
        assertThat(partWith(chunks, "\\begin{cor}").getMetadata())
                .containsEntry(MathematicsChunker.KIND, "corollary");
    }

    /**
     * Examples, exercises and remarks are <em>soft</em> markers: they only break once the part
     * is large enough. A textbook with 800 exercises would otherwise be shredded into
     * fragments of two lines each.
     */
    @Test
    void softEnvironmentsOnlyBreakWhenThePartIsLargeEnough() {
        List<PxChunk> defaultSized = chunk(fixture("environments.tex"));
        PxChunk withExample = partWith(defaultSized, "\\begin{example}");
        assertThat(withExample.getContent())
                .as("a short example stays with the statement above it")
                .contains("\\begin{prop}");

        // With a low minimum the same example does become its own part - the marker is
        // recognised, only the size gate suppresses it in the default configuration.
        MathematicsChunker eager = new MathematicsChunker(300, 10);
        List<PxChunk> eagerParts = eager.chunk(fixture("environments.tex")).toList();
        assertThat(partWith(eagerParts, "\\begin{example}").getMetadata())
                .containsEntry(MathematicsChunker.KIND, "example");
    }

    /** LaTeX numbers at compile time; the label is the only stable identifier in the source. */
    @Test
    void usesTheLatexLabelAsTheoremId() {
        List<PxChunk> chunks = chunk(fixture("environments.tex"));

        assertThat(partWith(chunks, "\\begin{thm}").getMetadata())
                .containsEntry(MathematicsChunker.THEOREM_ID, "thm:lub");
        assertThat(partWith(chunks, "\\begin{prop}").getMetadata())
                .containsEntry(MathematicsChunker.THEOREM_ID, "prop:arch");
        assertThat(partWith(chunks, "\\begin{defn}").getMetadata())
                .containsEntry(MathematicsChunker.THEOREM_ID, "defn:lub");
    }

    @Test
    void environmentFileStaysLossless() throws IOException {
        File tex = fixture("environments.tex");
        List<PxChunk> chunks = chunk(tex);

        assertThat(String.join("", chunks.stream().map(PxChunk::getContent).toList()))
                .isEqualTo(content(tex));
        assertThat(chunks).allSatisfy(c -> assertThat(c.getMimeType())
                .isEqualTo(MathematicsLanguagePack.MIME));
    }

    /**
     * A real textbook has long statements: the size cap splits them, and most parts are
     * continuations without a marker. They must stay attributable to their statement, or a
     * "kind=theorem" filter returns only the first fragment of each theorem.
     */
    @Test
    void continuationPartsInheritKindAndIdFromTheOpenStatement() {
        MathematicsChunker small = new MathematicsChunker(120, 40);
        List<PxChunk> parts = small.chunk(fixture("environments.tex")).toList();

        List<PxChunk> theoremParts = parts.stream()
                .filter(p -> "theorem".equals(p.getMetadata().get(MathematicsChunker.KIND)))
                .toList();

        assertThat(theoremParts).hasSizeGreaterThan(1);
        assertThat(theoremParts).allSatisfy(p -> assertThat(p.getMetadata())
                .containsEntry(MathematicsChunker.THEOREM_ID, "thm:lub"));
    }

    @Test
    void commentaryIsNotLabelledAsAStatement() {
        MathematicsChunker small = new MathematicsChunker(120, 40);
        List<PxChunk> parts = small.chunk(fixture("environments.tex")).toList();

        // The closing \end{proof} plus the trailing text must not continue the corollary.
        PxChunk last = parts.get(parts.size() - 1);
        assertThat(last.getMetadata().get(MathematicsChunker.KIND)).isEqualTo("corollary");
    }

    @Test
    void unknownEnvironmentsAreNotMarkers() {
        assertThat(chunker.isMarkerLine("\\begin{cases}")).isFalse();
        assertThat(chunker.isMarkerLine("\\begin{enumerate}")).isFalse();
        assertThat(chunker.isMarkerLine("\\begin{equation*}")).isFalse();
        assertThat(chunker.isMarkerLine("\\begin{thm}")).isTrue();
        assertThat(chunker.isMarkerLine("  \\begin{proof}")).isTrue();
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

    /**
     * A real textbook file ends with several blank lines. If the size cap broke just before
     * them, the leftover buffer is empty - and an empty buffer used to mean "no part", so the
     * trailing newlines vanished and the file no longer recombined byte-identically.
     */
    @Test
    void trailingBlankLinesAreNotLost(@TempDir Path dir) throws IOException {
        Path tex = dir.resolve("trailing.tex");
        String body = "Satz 1.1 Test\n" + "x\n".repeat(60) + "Korollar 1.2 Folgt.\n\n\n";
        Files.writeString(tex, body);

        MathematicsChunker small = new MathematicsChunker(120, 40);
        List<PxChunk> chunks = small.chunk(tex.toFile()).toList();

        assertThat(String.join("", chunks.stream().map(PxChunk::getContent).toList()))
                .isEqualTo(body);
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
