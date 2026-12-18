package de.spraener.prjxp.common.language;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contract tests for {@link LanguagePack#isSemanticGraphNode} and the
 * MIME -> packs lookup on {@link LanguagePackRegistry}.
 */
class LanguagePackSemanticNodeTest {

    private static LanguagePack pack(String language, String mimeType) {
        return new LanguagePack() {
            @Override
            public String language() {
                return language;
            }

            @Override
            public String mimeType() {
                return mimeType;
            }
        };
    }

    @Test
    void defaultAnswerIsFalse() {
        LanguagePack pack = pack("x", "text/x-x");

        assertThat(pack.isSemanticGraphNode("text/x-x", Map.of())).isFalse();
        assertThat(pack.isSemanticGraphNode("text/x-x",
                Map.of("pxchunk_metadata.cobol_code_section", "program"))).isFalse();
    }

    @Test
    void packsForMimeFindsPackByItsMimeType() {
        LanguagePack cobol = pack("cobol", "text/x-cobol-code");
        LanguagePackRegistry registry = new LanguagePackRegistry(List.of(cobol), List.of());

        assertThat(registry.packsForMime("text/x-cobol-code")).containsExactly(cobol);
    }

    @Test
    void packsForMimeWithoutMatchIsEmpty() {
        LanguagePackRegistry registry = new LanguagePackRegistry(
                List.of(pack("cobol", "text/x-cobol-code")), List.of());

        assertThat(registry.packsForMime("application/octet-stream")).isEmpty();
        assertThat(registry.packsForMime(null)).isEmpty();
    }

    @Test
    void packsForMimeKeepsSplitHalves() {
        LanguagePack chunkerHalf = pack("java", "text/x-java-code");
        LanguagePack retrieverHalf = pack("java", "text/x-java-code");
        LanguagePackRegistry registry =
                new LanguagePackRegistry(List.of(chunkerHalf, retrieverHalf), List.of());

        assertThat(registry.packsForMime("text/x-java-code"))
                .containsExactly(chunkerHalf, retrieverHalf);
    }
}
