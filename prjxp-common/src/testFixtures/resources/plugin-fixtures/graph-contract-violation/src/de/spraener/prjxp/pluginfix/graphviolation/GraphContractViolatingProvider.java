package de.spraener.prjxp.pluginfix.graphviolation;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackProvider;

import java.util.Optional;

/**
 * Test fixture: a pack whose codeGraph() capability throws a linkage error,
 * simulating a broken graph linkage. Must be rejected at load time.
 */
public class GraphContractViolatingProvider implements LanguagePackProvider {

    @Override
    public LanguagePack create() {
        return new GraphContractViolatingPack();
    }

    public static class GraphContractViolatingPack implements LanguagePack {
        @Override
        public String language() {
            return "graphviolation";
        }

        @Override
        public String mimeType() {
            return "text/x-graphviolation-code";
        }

        @Override
        public Optional<CodeGraphBuilder> codeGraph() {
            throw new NoClassDefFoundError("simulated graph linkage error");
        }
    }
}
