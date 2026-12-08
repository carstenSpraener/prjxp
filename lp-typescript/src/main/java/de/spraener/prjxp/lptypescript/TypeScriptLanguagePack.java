package de.spraener.prjxp.lptypescript;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.reader.FileViewProvider;
import de.spraener.prjxp.common.retrieval.GoldenRetriever;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;

import java.io.File;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * External language pack for TypeScript: chunker, retriever and file-view provider.
 * No code graph and no source skeletonizer — TypeScript has neither today.
 */
public class TypeScriptLanguagePack implements LanguagePack {
    public static final String LANGUAGE = "typescript";

    private final TypeScriptCodeChunker chunker = new TypeScriptCodeChunker();
    private volatile TypeScriptRetriever retriever = new TypeScriptRetriever(null);
    private final TypeScriptFileViewProvider fileViewProvider = new TypeScriptFileViewProvider();

    @Override public String language() { return LANGUAGE; }
    @Override public String mimeType() { return TypeScriptCodeChunker.TYPESCRIPT_CODE_MIME_TYPE; }
    @Override public Stream<PxChunker> findPxChunkers(File f) {
        return Stream.of((PxChunker) chunker).filter(c -> c.matches(f));
    }

    @Override public Optional<GoldenRetriever> retriever() { return Optional.of(retriever); }
    @Override public Optional<FileViewProvider> fileViewProvider() { return Optional.of(fileViewProvider); }

    @Override public void bind(PxChunkDaoProvider chunkDaoProvider) {
        this.retriever = new TypeScriptRetriever(chunkDaoProvider);
    }
}
