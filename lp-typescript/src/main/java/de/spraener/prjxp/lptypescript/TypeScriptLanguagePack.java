package de.spraener.prjxp.lptypescript;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.reader.FileViewProvider;
import de.spraener.prjxp.common.retrieval.GoldenRetriever;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import de.spraener.prjxp.lptypescript.graph.TypeScriptCodeGraphBuilder;

import java.io.File;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * External language pack for TypeScript: chunker, retriever, file-view provider and code graph.
 * No source skeletonizer — TypeScript has none.
 */
public class TypeScriptLanguagePack implements LanguagePack {
    public static final String LANGUAGE = "typescript";

    private final TypeScriptCodeChunker chunker = new TypeScriptCodeChunker();
    private volatile TypeScriptRetriever retriever = new TypeScriptRetriever(null);
    private final TypeScriptFileViewProvider fileViewProvider = new TypeScriptFileViewProvider();
    /** Graph side: builds the TS code knowledge graph; a single instance, {@code beginRun} resets its state. */
    private final TypeScriptCodeGraphBuilder codeGraphBuilder = new TypeScriptCodeGraphBuilder();

    @Override public String language() { return LANGUAGE; }
    @Override public String mimeType() { return TypeScriptCodeChunker.TYPESCRIPT_CODE_MIME_TYPE; }
    @Override public Set<String> fileExtensions() { return Set.of("ts"); }
    @Override public Stream<PxChunker> findPxChunkers(File f) {
        return Stream.of((PxChunker) chunker).filter(c -> c.matches(f));
    }

    @Override public Optional<GoldenRetriever> retriever() { return Optional.of(retriever); }
    @Override public Optional<CodeGraphBuilder> codeGraph() { return Optional.of(codeGraphBuilder); }
    @Override public Optional<FileViewProvider> fileViewProvider() { return Optional.of(fileViewProvider); }

    @Override
    public boolean isSemanticGraphNode(String mimeType, Map<String, String> metadata) {
        return TypeScriptCodeChunker.TYPESCRIPT_CODE_MIME_TYPE.equals(mimeType)
                && TypeScriptCodeSection.CLASS_FRAME.getName().equals(
                        metadata.get(PxChunk.metadataFieldKey(TypeScriptCodeChunker.MDKEY_CODESECTION)));
    }

    @Override public void bind(PxChunkDaoProvider chunkDaoProvider) {
        this.retriever = new TypeScriptRetriever(chunkDaoProvider);
    }
}
