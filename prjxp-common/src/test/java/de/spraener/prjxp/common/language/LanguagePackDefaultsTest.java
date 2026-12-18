package de.spraener.prjxp.common.language;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LanguagePackDefaultsTest {

    @Test
    void providesNoSkeletonizerByDefault() {
        LanguagePack pack = new LanguagePack() {
            @Override
            public String language() {
                return "x";
            }

            @Override
            public String mimeType() {
                return "text/x-x";
            }
        };
        assertThat(pack.sourceSkeletonizer()).isEmpty();
    }
}
