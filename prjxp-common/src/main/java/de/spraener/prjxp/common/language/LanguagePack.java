package de.spraener.prjxp.common.language;

import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.reader.FileViewProvider;
import de.spraener.prjxp.common.reader.SourceSkeletonizer;
import de.spraener.prjxp.common.retrieval.GoldenRetriever;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;

import java.io.File;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * A LanguagePack bundles everything prjxp needs to support one programming language:
 * a chunking side (files -> PxChunks) and a retrieval side (a GoldenRetriever).
 *
 * <p>Built-in packs are Spring beans inside the engine modules (chunk-norris / golden-retriever).
 * External packs are provided by plugin JARs via {@link LanguagePackProvider} and loaded
 * into the {@link LanguagePackRegistry} at startup; a plugin only needs to depend on
 * prjxp-common.
 */
public interface LanguagePack {

    /** Unique language identifier, e.g. "java", "typescript", "csharp". */
    String language();

    /** MIME type carried by this pack's chunks, e.g. "text/x-java-code". */
    String mimeType();

    /**
     * File extensions this pack can chunk, without the leading dot (e.g. {@code Set.of("cs")}).
     *
     * <p>Used to pre-fill a new project's {@code chunoWhiteList} from everything the host can
     * actually process instead of a hard-coded default. Keep this in sync with the pack's
     * chunker {@code matches(...)} predicates.
     *
     * <p>Default {@code empty} keeps every existing pack — and every plugin compiled against an
     * older API — working; it simply contributes no default extension.
     */
    default Set<String> fileExtensions() {
        return Set.of();
    }

    /**
     * True when this pack contributes prose documents (a textbook, a documentation set)
     * rather than source code. The {@code sourceType=code|docs} filter derives its boundary
     * from this flag: a MIME type is code exactly when a non-prose pack claims it.
     *
     * <p>Default {@code false} keeps every existing pack — and every plugin compiled against
     * an older API — a code pack. That is the safe assumption, because it is what they were.
     */
    default boolean prose() {
        return false;
    }

    /** Chunker side: chunkers that can process the given file (extension and/or content). */
    default Stream<PxChunker> findPxChunkers(File f) {
        return Stream.empty();
    }

    /** Post-walk chunkers: run once after the file walk (e.g. JavaDependenciesChunker). */
    default Stream<PxChunker> listPostWalkChunkers() {
        return Stream.empty();
    }

    /** Retriever side: this pack's retriever, or empty if not provided. */
    default Optional<GoldenRetriever> retriever() {
        return Optional.empty();
    }

    /**
     * Graph side: this pack's {@link CodeGraphBuilder}, or empty if the language cannot
     * build a code graph. The builder is driven in the pre-walk (AST → graph), then rated
     * by a {@link GraphWeighter}; the result feeds the {@code graph} tool and the
     * {@code leiden_cluster_id}/{@code leiden_weight} chunk metadata.
     */
    default Optional<CodeGraphBuilder> codeGraph() {
        return Optional.empty();
    }

    /**
     * True when a chunk of this pack is a node of the semantic graph (the chunk-similarity
     * graph built in tibed from embedding neighbours).
     *
     * <p>This is a per-language granularity decision, not a capability flag: Java and
     * TypeScript answer {@code true} only for their class frames, COBOL for programs, JCL
     * for jobs. Member chunks (methods, paragraphs, steps) are deliberately excluded —
     * they are retrieval targets, not semantic entities.
     *
     * <p>Default {@code false} keeps every existing pack — and every plugin compiled
     * against an older API — working: a pack that declares nothing contributes no
     * semantic-graph node.
     *
     * @param mimeType the chunk's MIME type, as produced by {@link #mimeType()}
     * @param metadata the chunk's raw metadata map as exposed by the embedding store;
     *                 keys are the Lucene field names, e.g.
     *                 {@code pxchunk_metadata.cobol_code_section}
     */
    default boolean isSemanticGraphNode(String mimeType, Map<String, String> metadata) {
        return false;
    }

    /**
     * Reader side: this pack's {@link FileViewProvider} for lossless {@code readFile}
     * rendering, or empty if not provided (the host falls back to the generic reader).
     *
     * <p>Built-in packs are Spring-managed and register their providers as plain
     * {@code FileViewProvider} beans, so they use the default no-op. External (plugin)
     * packs — which are instantiated no-arg inside an isolating class loader and cannot
     * be Spring beans — override this to expose their provider to the host's
     * {@code FileViewRegistry}.
     */
    default Optional<FileViewProvider> fileViewProvider() {
        return Optional.empty();
    }

    /** Reducer side: this pack's source skeletonizer, or empty if it has none. */
    default Optional<SourceSkeletonizer> sourceSkeletonizer() {
        return Optional.empty();
    }

    /**
     * Optional host binding: the host calls this once after loading the pack,
     * before first use, to hand the pack's retriever access to the embedding
     * store (the {@link PxChunkDaoProvider}).
     *
     * <p>Built-in packs are Spring-managed and already receive their dependencies
     * via constructor injection, so they use the default no-op. External (plugin)
     * packs — which are instantiated no-arg inside an isolating class loader and
     * cannot be Spring-injected — override this to create a store-aware retriever,
     * enabling full part reassembly and parent-frame enrichment in the host
     * retrieval path. Without a binding the retriever degrades gracefully to
     * best-effort (parts/parents only from the chunks handed in per request).
     */
    default void bind(PxChunkDaoProvider chunkDaoProvider) {
    }
}
