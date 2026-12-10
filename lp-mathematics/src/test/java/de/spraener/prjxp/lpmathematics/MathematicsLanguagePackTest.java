package de.spraener.prjxp.lpmathematics;

import de.spraener.prjxp.common.language.LanguagePack;
import org.junit.jupiter.api.Test;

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
    void providerCreatesANewPack() {
        LanguagePack created = new MathematicsLanguagePackProvider().create();

        assertThat(created).isInstanceOf(MathematicsLanguagePack.class);
        assertThat(created.language()).isEqualTo("mathematics");
    }
}
