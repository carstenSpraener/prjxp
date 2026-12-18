package de.spraener.prjxp.lpcobol;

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

public class CobolLanguagePack implements LanguagePack {
    public static final String LANGUAGE = "cobol";
    public static final String MIME_TYPE = "text/x-cobol-code";

    private final CobolCodeChunker chunker = new CobolCodeChunker();
    private final CobolBmsChunker bmsChunker = new CobolBmsChunker();
    private final CobolCodeGraphBuilder codeGraphBuilder = new CobolCodeGraphBuilder();
    private final CobolFileViewProvider fileViewProvider = new CobolFileViewProvider();
    private final CobolSourceSkeletonizer sourceSkeletonizer = new CobolSourceSkeletonizer();
    private volatile CobolRetriever retriever = new CobolRetriever();

    @Override public String language() { return LANGUAGE; }
    @Override public String mimeType() { return MIME_TYPE; }

    /** Extensions claimed by {@link #findPxChunkers(File)} — see {@link LanguagePack#fileExtensions()}. */
    @Override
    public java.util.Set<String> fileExtensions() {
        return java.util.Set.of("cbl", "cob", "cpy", "bms");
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
        this.retriever = new CobolRetriever(chunkDaoProvider);
    }

    @Override
    public Stream<PxChunker> findPxChunkers(File f) {
        Stream<PxChunker> code =
                chunker.matches(f) ? Stream.of(chunker) : Stream.empty();
        Stream<PxChunker> bms =
                bmsChunker.matches(f) ? Stream.of(bmsChunker) : Stream.empty();
        return Stream.concat(code, bms);
    }

    @Override
    public boolean isSemanticGraphNode(String mimeType, Map<String, String> metadata) {
        return MIME_TYPE.equals(mimeType)
                && CobolCodeSection.PROGRAM.getName().equals(
                        metadata.get(PxChunk.metadataFieldKey(CobolCodeSection.METADATA_KEY)));
    }
}
