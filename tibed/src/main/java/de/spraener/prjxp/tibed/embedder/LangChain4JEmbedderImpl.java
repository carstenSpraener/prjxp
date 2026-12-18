package de.spraener.prjxp.tibed.embedder;

import de.spraener.prjxp.common.config.ProjectDefinition;
import de.spraener.prjxp.common.embedding.EmbeddingProfile;
import de.spraener.prjxp.common.embedding.ProjectEmbeddingModelResolver;
import de.spraener.prjxp.common.model.EmbeddedChunkRecord;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.tibed.EmbeddingExecutor;
import de.spraener.prjxp.tibed.PxChunk2TextSegmentConverter;
import de.spraener.prjxp.tibed.config.EmbeddingStoreSupplier;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import lombok.extern.java.Log;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Default {@link EmbeddingExecutor}: embeds chunks with the model of the owning project.
 *
 * <p>The embedding model is never injected as a singleton anymore — it is resolved per project
 * through {@link ProjectEmbeddingModelResolver}, so an index written for one project can never be
 * mixed with another model. The two-argument constructor exists for standalone/legacy callers and
 * tests (fixed model, no project context).
 */
@Service
@Primary
@Log
public class LangChain4JEmbedderImpl implements EmbeddingExecutor {

    /** Fixed model for legacy/test callers; {@code null} when a resolver is present. */
    private final EmbeddingModel legacyModel;
    private final EmbeddingStoreSupplier storeSupplier;
    private final ProjectEmbeddingModelResolver resolver;

    @Autowired
    public LangChain4JEmbedderImpl(EmbeddingStoreSupplier storeSupplier, ProjectEmbeddingModelResolver resolver) {
        this(null, storeSupplier, resolver);
    }

    /** Legacy/test constructor: one fixed model, no project-specific resolution. */
    public LangChain4JEmbedderImpl(EmbeddingModel embeddingModel, EmbeddingStoreSupplier storeSupplier) {
        this(embeddingModel, storeSupplier, null);
    }

    private LangChain4JEmbedderImpl(EmbeddingModel legacyModel, EmbeddingStoreSupplier storeSupplier,
                                    ProjectEmbeddingModelResolver resolver) {
        this.legacyModel = legacyModel;
        this.storeSupplier = storeSupplier;
        this.resolver = resolver;
    }

    @Override
    public void execute(EmbeddingStore<TextSegment> store, List<PxChunk> chunks, ProjectDefinition def) {
        if (chunks.isEmpty()) {
            log.info("Skipping empty batch of chunks");
            return;
        }
        List<EmbeddedChunkRecord> records = embed(chunks, def);
        if (records.isEmpty()) {
            return;
        }
        List<Embedding> embeddings = records.stream().map(r -> Embedding.from(r.vector())).toList();
        List<TextSegment> segments = records.stream()
                .map(r -> PxChunk2TextSegmentConverter.convert(r.toPxChunk()))
                .toList();

        // Nur das Schreiben in die DB synchronisieren
        synchronized (storeSupplier) {
            store.addAll(embeddings, segments);
        }
    }

    @Override
    public List<EmbeddedChunkRecord> embed(List<PxChunk> chunks, ProjectDefinition def) {
        if (chunks.isEmpty()) {
            return List.of();
        }
        List<PxChunk> valid = chunks.stream()
                .filter(c -> StringUtils.hasText(c.getContent()))
                .toList();

        // FULLTEXT parts get a deterministic placeholder vector (no embedding API cost);
        // the doc still exists in the index for lossless readFile.
        List<PxChunk> fulltext = valid.stream().filter(LangChain4JEmbedderImpl::isFulltext).toList();
        List<PxChunk> normal = valid.stream().filter(c -> !isFulltext(c)).toList();

        EmbeddingProfile profile = resolver == null ? null : resolver.profileOf(def);
        EmbeddingModel model = resolver == null ? legacyModel : resolver.modelFor(def);
        int dim = profile != null ? profile.dimension() : model.dimension();
        String modelName = profile != null ? profile.modelName() : null;

        List<Embedding> embeddings = new ArrayList<>();
        if (!normal.isEmpty()) {
            embeddings.addAll(model.embedAll(
                    normal.stream().map(PxChunk2TextSegmentConverter::convertWithEmbeddingPrefix).toList()).content());
        }
        for (int i = 0; i < fulltext.size(); i++) {
            embeddings.add(placeholderEmbedding(dim));
        }

        List<EmbeddedChunkRecord> records = new ArrayList<>(embeddings.size());
        int i = 0;
        for (PxChunk c : normal) {
            if (modelName != null) {
                c.getMetadata().put(PxChunk.METADATA_EMBEDDING_MODEL, modelName);
            }
            records.add(EmbeddedChunkRecord.from(c, embeddings.get(i++).vector()));
        }
        for (PxChunk c : fulltext) {
            records.add(EmbeddedChunkRecord.from(c, embeddings.get(i++).vector()));
        }
        return records;
    }

    private static boolean isFulltext(PxChunk c) {
        return c.getMetadata() != null
                && PxChunk.FULLTEXT_MARKER.equals(c.getMetadata().get(PxChunk.PXCHUNK_TYPE));
    }

    /**
     * Deterministic placeholder vector for FULLTEXT parts (no embedding API cost).
     * All ones — a zero vector is NOT usable: Lucene's COSINE KNN would produce NaN
     * (VectorUtil.cosine asserts finiteness). A fixed unit vector scores ~0.5 against
     * any real query, i.e. it never outranks genuinely similar chunks; FULLTEXT docs
     * are excluded from vector results via the pxchunk_type marker filter anyway.
     */
    private static Embedding placeholderEmbedding(int dim) {
        float[] vector = new float[dim];
        java.util.Arrays.fill(vector, 1f);
        return Embedding.from(vector);
    }
}
