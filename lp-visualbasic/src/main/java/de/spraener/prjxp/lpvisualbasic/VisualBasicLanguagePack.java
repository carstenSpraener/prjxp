package de.spraener.prjxp.lpvisualbasic;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.reader.FileViewProvider;
import de.spraener.prjxp.common.reader.SourceSkeletonizer;
import de.spraener.prjxp.common.retrieval.GoldenRetriever;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import de.spraener.prjxp.lpvisualbasic.graph.VisualBasicCodeGraphBuilder;

import java.io.File;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

public class VisualBasicLanguagePack implements LanguagePack {
    public static final String LANGUAGE = "visualbasic";

    private final VisualBasicCodeChunker chunker = new VisualBasicCodeChunker();
    private volatile VisualBasicRetriever retriever = new VisualBasicRetriever(null);
    private final VisualBasicFileViewProvider fileViewProvider = new VisualBasicFileViewProvider();
    private final VisualBasicSourceSkeletonizer sourceSkeletonizer = new VisualBasicSourceSkeletonizer();
    /** Graph side: builds the VB code knowledge graph; a single instance, {@code beginRun} resets its state. */
    private final VisualBasicCodeGraphBuilder codeGraphBuilder = new VisualBasicCodeGraphBuilder();

    @Override public String language() { return LANGUAGE; }
    @Override public String mimeType() { return VisualBasicCodeChunker.VISUAL_BASIC_CODE_MIME_TYPE; }
    @Override public Set<String> fileExtensions() { return Set.of("vb", "bas", "cls", "frm"); }
    @Override public Stream<PxChunker> findPxChunkers(File f) {
        return chunker.matches(f) ? Stream.of(chunker) : Stream.empty();
    }

    @Override public Optional<GoldenRetriever> retriever() { return Optional.of(retriever); }
    @Override public Optional<CodeGraphBuilder> codeGraph() { return Optional.of(codeGraphBuilder); }
    @Override public Optional<FileViewProvider> fileViewProvider() { return Optional.of(fileViewProvider); }
    @Override public Optional<SourceSkeletonizer> sourceSkeletonizer() { return Optional.of(sourceSkeletonizer); }

    @Override public void bind(PxChunkDaoProvider chunkDaoProvider) {
        this.retriever = new VisualBasicRetriever(chunkDaoProvider);
    }
}
