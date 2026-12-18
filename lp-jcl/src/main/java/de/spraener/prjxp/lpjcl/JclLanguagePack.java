package de.spraener.prjxp.lpjcl;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.reader.FileViewProvider;
import de.spraener.prjxp.common.reader.SourceSkeletonizer;
import de.spraener.prjxp.common.retrieval.GoldenRetriever;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;

import java.io.File;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

public class JclLanguagePack implements LanguagePack {
    public static final String LANGUAGE = "jcl";
    public static final String MIME_TYPE = "text/x-jcl-code";

    private final JclCodeChunker chunker = new JclCodeChunker();
    private final JclCodeGraphBuilder codeGraphBuilder = new JclCodeGraphBuilder();
    private final JclFileViewProvider fileViewProvider = new JclFileViewProvider();
    private final JclSourceSkeletonizer sourceSkeletonizer = new JclSourceSkeletonizer();
    private volatile JclRetriever retriever = new JclRetriever();

    @Override public String language() { return LANGUAGE; }
    @Override public String mimeType() { return MIME_TYPE; }

    /** Extensions claimed by {@link #findPxChunkers(File)} — see {@link LanguagePack#fileExtensions()}. */
    @Override
    public java.util.Set<String> fileExtensions() {
        return java.util.Set.of("jcl", "prc", "proc");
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
        this.retriever = new JclRetriever(chunkDaoProvider);
    }

    @Override
    public Stream<PxChunker> findPxChunkers(File f) {
        return chunker.matches(f) ? Stream.of(chunker) : Stream.empty();
    }

    @Override
    public boolean isSemanticGraphNode(String mimeType, Map<String, String> metadata) {
        return MIME_TYPE.equals(mimeType)
                && JclCodeSection.JOB.getName().equals(
                        metadata.get(PxChunk.metadataFieldKey(JclCodeSection.METADATA_KEY)));
    }
}
