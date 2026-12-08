package de.spraener.prjxp.lptypescript;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackProvider;

public class TypeScriptLanguagePackProvider implements LanguagePackProvider {
    @Override public LanguagePack create() { return new TypeScriptLanguagePack(); }
}
