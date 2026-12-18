package de.spraener.prjxp.lppl1;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackProvider;

public class PliLanguagePackProvider implements LanguagePackProvider {
    @Override
    public LanguagePack create() {
        return new PliLanguagePack();
    }
}
