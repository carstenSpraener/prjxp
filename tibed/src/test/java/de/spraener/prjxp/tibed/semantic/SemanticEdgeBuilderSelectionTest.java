package de.spraener.prjxp.tibed.semantic;

import de.spraener.prjxp.chuno.language.JavaChunkerPack;
import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.lucene.VectorChunk;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The host selects semantic-graph nodes purely through the language packs; tibed no
 * longer knows any language, MIME or section literal. These tests pin the contract:
 * the pack decides, the host falls back to the doc MIME set only when no pack claims
 * the MIME.
 */
class SemanticEdgeBuilderSelectionTest {

    private static final String JAVA_SECTION_KEY =
            PxChunk.metadataFieldKey("java_code_section");
    private static final String TS_SECTION_KEY =
            PxChunk.metadataFieldKey("typescript_code_section");
    private static final String COBOL_SECTION_KEY =
            PxChunk.metadataFieldKey("cobol_code_section");

    private static final LanguagePack TS_PACK = new LanguagePack() {
        @Override public String language() { return "typescript"; }
        @Override public String mimeType() { return "text/x-typescript-code"; }
        @Override public boolean isSemanticGraphNode(String mimeType, Map<String, String> metadata) {
            return "text/x-typescript-code".equals(mimeType)
                    && "classFrame".equals(metadata.get(TS_SECTION_KEY));
        }
    };

    private static final LanguagePack COBOL_PROGRAM_ONLY_PACK = new LanguagePack() {
        @Override public String language() { return "cobol"; }
        @Override public String mimeType() { return "text/x-cobol-code"; }
        @Override public boolean isSemanticGraphNode(String mimeType, Map<String, String> metadata) {
            return "text/x-cobol-code".equals(mimeType)
                    && "program".equals(metadata.get(COBOL_SECTION_KEY));
        }
    };

    private static SemanticEdgeBuilder builder(LanguagePack... extraPacks) {
        List<LanguagePack> packs = new java.util.ArrayList<>();
        packs.add(new JavaChunkerPack(null, null, null));
        packs.addAll(List.of(extraPacks));
        return new SemanticEdgeBuilder(new LanguagePackRegistry(packs, List.of()));
    }

    private static VectorChunk chunk(String id, String mime, String sectionKey, String section) {
        Map<String, String> metadata = new HashMap<>();
        if (mime != null) {
            metadata.put(PxChunk.PXCHUNK_MIME_TYPE, mime);
        }
        if (sectionKey != null) {
            metadata.put(sectionKey, section);
        }
        return new VectorChunk(VectorChunk.nodeIdFor("p", id, 0), id, "p", 0,
                new float[]{1f, 0f, 0f}, id, metadata);
    }

    private static Set<String> selectedIds(SemanticEdgeBuilder builder, List<VectorChunk> chunks) {
        return builder.selectInputChunks(chunks).stream()
                .map(VectorChunk::id)
                .collect(Collectors.toSet());
    }

    @Test
    void javaAndTypeScriptSelectExactlyTheirClassFrames() {
        SemanticEdgeBuilder builder = builder(TS_PACK);
        List<VectorChunk> fixture = List.of(
                chunk("JavaClass", "text/x-java-code", JAVA_SECTION_KEY, "classFrame"),
                chunk("JavaMethod", "text/x-java-code", JAVA_SECTION_KEY, "method"),
                chunk("JavaImports", "text/x-java-code", JAVA_SECTION_KEY, "imports"),
                chunk("TsClass", "text/x-typescript-code", TS_SECTION_KEY, "classFrame"),
                chunk("TsMethod", "text/x-typescript-code", TS_SECTION_KEY, "method"));

        assertThat(selectedIds(builder, fixture))
                .containsExactlyInAnyOrder("JavaClass", "TsClass");
    }

    @Test
    void markdownIsSelectedWithoutAnyPack() {
        SemanticEdgeBuilder builder = builder();

        assertThat(selectedIds(builder, List.of(
                chunk("doc", "text/markdown", null, null))))
                .containsExactly("doc");
    }

    @Test
    void unknownMimeWithoutPackIsNotSelected() {
        SemanticEdgeBuilder builder = builder();

        assertThat(builder.selectInputChunks(List.of(
                chunk("blob", "application/octet-stream", null, null)))).isEmpty();
    }

    @Test
    void newPackControlsItsOwnGranularity() {
        SemanticEdgeBuilder builder = builder(COBOL_PROGRAM_ONLY_PACK);
        List<VectorChunk> fixture = List.of(
                chunk("Program", "text/x-cobol-code", COBOL_SECTION_KEY, "program"),
                chunk("Paragraph", "text/x-cobol-code", COBOL_SECTION_KEY, "paragraph"));

        assertThat(selectedIds(builder, fixture)).containsExactly("Program");
    }

    @Test
    void emptyMetadataDoesNotCrashAndIsNotSelected() {
        SemanticEdgeBuilder builder = builder(TS_PACK);

        assertThat(builder.selectInputChunks(List.of(
                chunk("empty", "text/x-typescript-code", null, null)))).isEmpty();
    }
}
