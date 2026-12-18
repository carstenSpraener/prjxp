package de.spraener.prjxp.lpjcl;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackProvider;

public class JclLanguagePackProvider implements LanguagePackProvider {
    @Override
    public LanguagePack create() {
        return new JclLanguagePack();
    }
}
