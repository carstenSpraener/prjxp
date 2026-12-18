package de.spraener.prjxp.lpcobol;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackProvider;

public class CobolLanguagePackProvider implements LanguagePackProvider {
    @Override
    public LanguagePack create() {
        return new CobolLanguagePack();
    }
}
