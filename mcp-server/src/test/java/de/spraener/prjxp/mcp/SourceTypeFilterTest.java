package de.spraener.prjxp.mcp;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SourceTypeFilterTest {

    private LanguagePackRegistry languagePacks;
    private SourceTypeFilter uut;

    @BeforeEach
    void setUp() {
        languagePacks = mock(LanguagePackRegistry.class);
        uut = new SourceTypeFilter(languagePacks);
    }

    private static LanguagePack pack(String language, String mime) {
        LanguagePack pack = mock(LanguagePack.class);
        when(pack.language()).thenReturn(language);
        when(pack.mimeType()).thenReturn(mime);
        return pack;
    }

    private static LanguagePack prosePack(String language, String mime) {
        LanguagePack pack = mock(LanguagePack.class);
        when(pack.language()).thenReturn(language);
        when(pack.mimeType()).thenReturn(mime);
        when(pack.prose()).thenReturn(true);
        return pack;
    }

    @Test
    void allAndUnknownValuesReturnNoFilter() {
        assertThat(uut.mimeFilters("all")).isEmpty();
        assertThat(uut.mimeFilters(null)).isEmpty();
        assertThat(uut.mimeFilters("prose")).isEmpty();
    }

    @Test
    void codeSelectsTheMimeTypesOfTheRegisteredPacks() {
        LanguagePack java = pack("java", "text/x-java-code");
        LanguagePack csharp = pack("csharp", "text/x-csharp-code");
        when(languagePacks.all()).thenReturn(List.of(java, csharp));

        assertThat(uut.mimeFilters("code"))
                .containsEntry(PxChunk.PXCHUNK_MIME_TYPE, "text/x-csharp-code|text/x-java-code");
    }

    @Test
    void docsIsTheNegationOfTheCodeMimes() {
        LanguagePack java = pack("java", "text/x-java-code");
        when(languagePacks.all()).thenReturn(List.of(java));

        assertThat(uut.mimeFilters("docs"))
                .containsEntry(PxChunk.PXCHUNK_MIME_TYPE, "!text/x-java-code");
    }

    /**
     * The regression that made a pure documentation project unsearchable: the doc filter used
     * to be a fixed list (text/markdown, application/pdf), so every chunk with any other prose
     * MIME - text/plain in godot-docs - was invisible for sourceType=docs. Deriving the code
     * side from the packs keeps every MIME no pack claims on the doc side.
     */
    @Test
    void proseMimeTypesNoPackClaimsStayOnTheDocSide() {
        LanguagePack java = pack("java", "text/x-java-code");
        when(languagePacks.all()).thenReturn(List.of(java));

        String docsMimes = uut.mimeFilters("docs").get(PxChunk.PXCHUNK_MIME_TYPE);

        assertThat(docsMimes).doesNotContain("text/plain");
        assertThat(docsMimes).doesNotContain("text/markdown");
        assertThat(docsMimes).startsWith("!");
        assertThat(uut.mimeFilters("code").get(PxChunk.PXCHUNK_MIME_TYPE)).doesNotContain("!");
    }

    /** Without any pack there is no code/docs boundary; a "!"-only spec would match everything. */
    @Test
    void withoutPacksNoFilterIsProduced() {
        when(languagePacks.all()).thenReturn(List.of());

        assertThat(uut.mimeFilters("code")).isEmpty();
        assertThat(uut.mimeFilters("docs")).isEmpty();
    }

    @Test
    void packsWithoutAMimeTypeAreIgnored() {
        LanguagePack java = pack("java", "text/x-java-code");
        LanguagePack broken = pack("broken", null);
        LanguagePack blank = pack("blank", "  ");
        when(languagePacks.all()).thenReturn(List.of(java, broken, blank));

        assertThat(uut.mimeFilters("code"))
                .containsEntry(PxChunk.PXCHUNK_MIME_TYPE, "text/x-java-code");
    }

    /**
     * A pack that chunks textbooks (mathematics, law, ...) is not a code pack. Without this
     * distinction the pack's MIME would count as code, and a prose corpus would be invisible
     * for sourceType=docs - the exact defect that made godot-docs unsearchable.
     */
    @Test
    void prosePackMimeIsNotCode() {
        LanguagePack java = pack("java", "text/x-java-code");
        LanguagePack mathematics = prosePack("mathematics", "text/x-mathematics");
        when(languagePacks.all()).thenReturn(List.of(java, mathematics));

        assertThat(uut.mimeFilters("code"))
                .containsEntry(PxChunk.PXCHUNK_MIME_TYPE, "text/x-java-code");
    }

    @Test
    void prosePackMimeIsNotExcludedFromDocs() {
        LanguagePack java = pack("java", "text/x-java-code");
        LanguagePack mathematics = prosePack("mathematics", "text/x-mathematics");
        when(languagePacks.all()).thenReturn(List.of(java, mathematics));

        assertThat(uut.mimeFilters("docs"))
                .containsEntry(PxChunk.PXCHUNK_MIME_TYPE, "!text/x-java-code");
    }

    /** Only prose packs: no code MIME exists, so neither side has anything to filter. */
    @Test
    void proseOnlyPacksProduceNoFilter() {
        LanguagePack mathematics = prosePack("mathematics", "text/x-mathematics");
        when(languagePacks.all()).thenReturn(List.of(mathematics));

        assertThat(uut.mimeFilters("code")).isEmpty();
        assertThat(uut.mimeFilters("docs")).isEmpty();
    }

    @Test
    void normalizationIsCaseAndWhitespaceInsensitive() {
        LanguagePack java = pack("java", "text/x-java-code");
        when(languagePacks.all()).thenReturn(List.of(java));

        assertThat(uut.mimeFilters(" DOCS "))
                .containsEntry(PxChunk.PXCHUNK_MIME_TYPE, "!text/x-java-code");
        assertThat(uut.mimeFilters("Code"))
                .containsEntry(PxChunk.PXCHUNK_MIME_TYPE, "text/x-java-code");
    }
}
