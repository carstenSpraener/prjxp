package de.spraener.prjxp.tibed;

import de.spraener.prjxp.common.config.ProjectDefinition;
import de.spraener.prjxp.common.model.EmbeddedChunkRecord;
import de.spraener.prjxp.common.model.PxChunk;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingStore;

import java.util.List;

/**
 * Computes and/or stores chunk embeddings.
 *
 * <p>The {@link ProjectDefinition} parameter selects the embedding model: a project may declare
 * its own model (see {@code ProjectEmbeddingModelResolver}); {@code null} means "use the global
 * configuration" (single-project mode, legacy callers).
 */
public interface EmbeddingExecutor {

    void execute(EmbeddingStore<TextSegment> store, List<PxChunk> chunks, ProjectDefinition def);

    /**
     * Computes embeddings only (no store write): prefix-aware, FULLTEXT chunks get placeholder vectors.
     * <p>
     * Alternative executors that only support direct store writes do not need to support export;
     * the default implementation therefore throws.
     */
    default List<EmbeddedChunkRecord> embed(List<PxChunk> chunks, ProjectDefinition def) {
        throw new UnsupportedOperationException("embed() is not supported by " + getClass().getSimpleName());
    }

    /** Legacy form: embeds with the global configuration. */
    default void execute(EmbeddingStore<TextSegment> store, List<PxChunk> chunks) {
        execute(store, chunks, null);
    }

    /** Legacy form: embeds with the global configuration. */
    default List<EmbeddedChunkRecord> embed(List<PxChunk> chunks) {
        return embed(chunks, null);
    }
}
