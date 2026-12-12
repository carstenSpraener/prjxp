package de.spraener.prjxp.lppl1;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.reader.FileViewProvider;
import de.spraener.prjxp.common.reader.SourceSkeletonizer;
import de.spraener.prjxp.common.retrieval.GoldenRetriever;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;

import java.io.File;
import java.util.Optional;
import java.util.stream.Stream;

public class PliLanguagePack implements LanguagePack {
    public static final String LANGUAGE = "pli";
    public static final String MIME_TYPE = "text/x-pl1-code";

    private final PliCodeChunker chunker = new PliCodeChunker();
    private final PliCodeGraphBuilder codeGraphBuilder = new PliCodeGraphBuilder();
    private final PliFileViewProvider fileViewProvider = new PliFileViewProvider();
    private final PliSourceSkeletonizer sourceSkeletonizer = new PliSourceSkeletonizer();
    private volatile PliRetriever retriever = new PliRetriever();

    @Override public String language() { return LANGUAGE; }
    @Override public String mimeType() { return MIME_TYPE; }

    /** Extensions claimed by {@link #findPxChunkers(File)} — see {@link LanguagePack#fileExtensions()}. */
    @Override
    public java.util.Set<String> fileExtensions() {
        return java.util.Set.of("pli", "pl1");
    }

    @Override
    public Optional<CodeGraphBuilder> codeGraph() {
        return Optional.of(codeGraphBuilder);
    }

    @Override
    public Optional<GoldenRetriever> retriever() {
        return Optional.of(retriever);
    }

    @Override
    public Optional<FileViewProvider> fileViewProvider() {
        return Optional.of(fileViewProvider);
    }

    @Override
    public Optional<SourceSkeletonizer> sourceSkeletonizer() {
        return Optional.of(sourceSkeletonizer);
    }

    @Override
    public void bind(PxChunkDaoProvider chunkDaoProvider) {
        this.retriever = new PliRetriever(chunkDaoProvider);
    }

    @Override
    public Stream<PxChunker> findPxChunkers(File f) {
        return chunker.matches(f) ? Stream.of(chunker) : Stream.empty();
    }
}
