package de.spraener.prjxp.lpvisualbasic;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackProvider;

public class VisualBasicLanguagePackProvider implements LanguagePackProvider {
    @Override public LanguagePack create() { return new VisualBasicLanguagePack(); }
}
