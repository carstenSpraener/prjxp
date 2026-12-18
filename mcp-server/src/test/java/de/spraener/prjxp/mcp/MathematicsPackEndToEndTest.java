package de.spraener.prjxp.mcp;

import de.spraener.prjxp.chuno.language.LanguagePackBroker;
import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end test with the REAL lp-mathematics plugin JAR.
 *
 * <p>lp-mathematics is the first <em>prose</em> pack. Three things can go wrong and are
 * checked here: the JAR is not loaded at all (wrong SPI entry, stale JAR), the chunker is
 * not reachable through the pack (matching broken), and - the subtle one - the pack's MIME
 * is classified as code, which would make a mathematics corpus invisible for
 * {@code sourceType=docs}.
 *
 * <p>The JAR is staged by the {@code stageLpMathematicsPlugin} task (see build.gradle) and
 * passed in via the {@code prjxp.mathematics.e2e.pluginDir} system property; only this test
 * points {@code prjxp.language-packs.dir} at it.
 */
@SpringBootTest(properties = {"prjxp.hub.enabled=true"})
class MathematicsPackEndToEndTest {

    @DynamicPropertySource
    static void pluginDir(DynamicPropertyRegistry registry) {
        registry.add("prjxp.language-packs.dir",
                () -> System.getProperty("prjxp.mathematics.e2e.pluginDir"));
    }

    @Autowired
    LanguagePackRegistry registry;

    @Autowired
    LanguagePackBroker broker;

    @Autowired
    SourceTypeFilter sourceTypeFilter;

    private LanguagePack mathematicsPack() {
        return registry.all().stream()
                .filter(pack -> "mathematics".equals(pack.language()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "lp-mathematics not in the registry: " + registry.all().stream()
                                .map(LanguagePack::language).toList()));
    }

    @Test
    void realPluginJarIsLoadedAsAProsePack() {
        LanguagePack pack = mathematicsPack();

        assertThat(pack.mimeType()).isEqualTo("text/x-mathematics");
        assertThat(pack.prose()).as("a prose pack must not be treated as code").isTrue();
        assertThat(pack.codeGraph()).isEmpty();
    }

    @Test
    void thePacksChunkerProducesMathematicsChunks() throws Exception {
        Path tex = Files.createTempFile("satz", ".tex");
        Files.writeString(tex, "\\section{Stetigkeit}\n\nSatz 4.2 (MWS) Sei f stetig.\n\n"
                + "Beweis: Nach dem ZWS existiert xi.\n");

        List<PxChunk> chunks = broker.findPxChunkers(tex.toFile())
                .flatMap(chunker -> chunker.chunk(tex.toFile()))
                .toList();

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(chunk ->
                assertThat(chunk.getMimeType()).isEqualTo("text/x-mathematics"));
        assertThat(chunks).anySatisfy(chunk ->
                assertThat(chunk.getMetadata()).containsEntry("mathematics.kind", "satz"));
    }

    /**
     * The regression this whole pack depends on: a prose pack must not be classified as code,
     * otherwise sourceType=docs is empty for a mathematics corpus.
     */
    @Test
    void mathematicsIsNotClassifiedAsCode() {
        assertThat(sourceTypeFilter.mimeFilters("docs").get(PxChunk.PXCHUNK_MIME_TYPE))
                .doesNotContain("text/x-mathematics");
        assertThat(sourceTypeFilter.mimeFilters("code").get(PxChunk.PXCHUNK_MIME_TYPE))
                .doesNotContain("text/x-mathematics");
    }
}
