package de.spraener.prjxp.lpmathematics;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackProvider;

/** SPI factory the host instantiates (no-arg, isolating class loader) at startup. */
public class MathematicsLanguagePackProvider implements LanguagePackProvider {

    @Override
    public LanguagePack create() {
        return new MathematicsLanguagePack();
    }
}
