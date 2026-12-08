package de.spraener.prjxp.lptypescript;

import de.spraener.prjxp.common.model.PxChunk;

public class TypeScriptChunkRanker implements ChunkRankingStrategy {
    public TypeScriptChunkRanker() {
    }

    @Override
    public boolean supports(PxChunk chunk) {
        return chunk.getMetadata().containsKey("typescript_code_section");
    }

    @Override
    public double rank(PxChunk chunk) {
        TypeScriptCodeSection section = TypeScriptCodeSection.fromName(chunk.getMetadata().get("typescript_code_section"));
        switch (section) {
            case CLASS_FRAME:
                return 0;
            case METHOD:
                return 10 * chunk.getContent().length();
            case METHOD_DOC:
                return 5;
            case DEPENDENCIE_INFO:
                return 0;
            case IMPORTS:
                return 0;
        }
        return 0;
    }
}
