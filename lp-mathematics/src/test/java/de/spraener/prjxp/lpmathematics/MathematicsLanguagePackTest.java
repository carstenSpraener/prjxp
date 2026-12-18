package de.spraener.prjxp.lpmathematics;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MathematicsLanguagePackTest {

    private final MathematicsLanguagePack pack = new MathematicsLanguagePack();

    @Test
    void declaresLanguageAndMime() {
        assertThat(pack.language()).isEqualTo("mathematics");
        assertThat(pack.mimeType()).isEqualTo("text/x-mathematics");
    }

    /**
     * The flag is load-bearing: the sourceType filter treats only non-prose packs as code.
     * A false here would classify a mathematics corpus as code.
     */
    @Test
    void isAProsePack() {
        assertThat(pack.prose()).isTrue();
    }

    @Test
    void hasNoCodeGraph() {
        assertThat(pack.codeGraph()).isEmpty();
    }

    @Test
    void hasNoRetriever() {
        assertThat(pack.retriever()).isEmpty();
    }

    @Test
    void chunkerMatchesTexFiles() {
        MathematicsChunker chunker = new MathematicsChunker();
        assertThat(chunker.matches(new File("kapitel01.tex"))).isTrue();
        assertThat(chunker.matches(new File("kapitel01.md"))).isFalse();
    }

    @Test
    void chunkerIsOfferedForTex() {
        List<PxChunker> chunkers = pack.findPxChunkers(new File("a.tex")).toList();

        assertThat(chunkers).hasSize(1);
        assertThat(chunkers.get(0)).isInstanceOf(MathematicsChunker.class);
    }

    @Test
    void noChunkerIsOfferedForForeignFiles() {
        assertThat(pack.findPxChunkers(new File("a.java"))).isEmpty();
    }

    @Test
    void chunksCarryThePackMime(@TempDir Path dir) throws IOException {
        Path tex = dir.resolve("satz.tex");
        Files.writeString(tex, "Satz 1.1 Test\n\nBeweis. Trivial.\n");

        List<PxChunk> chunks = pack.findPxChunkers(tex.toFile())
                .flatMap(c -> c.chunk(tex.toFile()))
                .toList();

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(c ->
                assertThat(c.getMimeType()).isEqualTo(MathematicsLanguagePack.MIME));
    }

    @Test
    void providerCreatesANewPack() {
        LanguagePack created = new MathematicsLanguagePackProvider().create();

        assertThat(created).isInstanceOf(MathematicsLanguagePack.class);
        assertThat(created.language()).isEqualTo("mathematics");
    }
}
