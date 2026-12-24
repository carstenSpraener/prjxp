package de.spraener.prjxp.tibed.signature;

import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.lucene.LuceneEmbeddingStore;
import de.spraener.prjxp.lucene.SignatureStats;
import de.spraener.prjxp.lucene.TfIdfSigner;
import de.spraener.prjxp.lucene.VectorChunk;
import de.spraener.prjxp.tibed.progress.ProgressListener;
import lombok.RequiredArgsConstructor;
import lombok.extern.java.Log;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * TF-IDF keyword layer (paper §3.3): per-chunk keywords and c-TF-IDF keywords per cluster.
 * <p>
 * Streaming: one term-major pass collects the document frequencies and the per-cluster term
 * frequencies ({@link SignatureStats}); a second, document-major pass recomputes the per-chunk
 * frequencies and writes the patch page by page. The batch never holds the term frequencies of
 * all chunks, which is what made the layer unusable for a large corpus.
 */
@Service
@RequiredArgsConstructor
@Log
public class SignatureBatch {

    static final String KEYWORDS_FIELD =
            PxChunk.PXCHUNK_METADATA + "." + "keywords";
    static final String CLUSTER_KEYWORDS_FIELD =
            PxChunk.PXCHUNK_METADATA + "." + "cluster_keywords";

    private static final String LEIDEN_CLUSTER_FIELD =
            PxChunk.PXCHUNK_METADATA + "." + GraphMetadata.LEIDEN_CLUSTER_ID;
    private static final String SEMANTIC_CLUSTER_FIELD =
            PxChunk.PXCHUNK_METADATA + "." + GraphMetadata.SEMANTIC_CLUSTER_ID;

    /** Documents per index page; one commit per page. */
    private static final int PAGE_SIZE = 2_048;

    private final PrjXPConfig config;

    public void run(String project, LuceneEmbeddingStore store) throws IOException {
        run(project, store, ProgressListener.NOOP);
    }

    /**
     * Computes TF-IDF keywords per chunk and c-TF-IDF keywords per cluster, then writes them into
     * the Lucene index page by page. Runs for ALL chunks in the project (code + docs).
     */
    public void run(String project, LuceneEmbeddingStore store, ProgressListener listener) throws IOException {
        ProgressListener progress = listener == null ? ProgressListener.NOOP : listener;
        PrjXPConfig.SignatureConfig sigCfg = config.getSignature();
        if (sigCfg == null || !sigCfg.isEnabled()) {
            return;
        }
        if (sigCfg.getMaxChunks() > 0) {
            long chunks = store.countByProject(project);
            if (chunks > sigCfg.getMaxChunks()) {
                log.warning("Signatures for " + project + " skipped: " + chunks
                        + " chunks exceed prjxp.signature.maxChunks=" + sigCfg.getMaxChunks()
                        + " (raise or disable the ceiling if this machine can afford the run)");
                return;
            }
        }

        TfIdfSigner signer = new TfIdfSigner(
                new TfIdfSigner.SignerConfig(sigCfg.getTopN(), sigCfg.getMinTermLength()));

        // 1. Document frequencies + per-cluster term frequencies (one term-major pass)
        SignatureStats stats = signer.stats(store, project);
        Map<String, List<String>> clusterKeywordsById = signer.signClusters(stats);

        // 2. Chunk keywords document by document, patched page by page
        long total = Math.max(0, store.countByProject(project));
        long[] done = {0};
        signer.signChunksPaged(store, project, stats, PAGE_SIZE, page -> {
            List<VectorChunk> updates = new ArrayList<>(page.size());
            for (TfIdfSigner.ChunkKeywords keywords : page) {
                String clusterKeywords = keywords.clusterId() == null
                        ? null
                        : joined(clusterKeywordsById.get(keywords.clusterId()));
                for (TfIdfSigner.ChunkPart part : keywords.parts()) {
                    updates.add(new VectorChunk(part.nodeId(), keywords.chunkId(), project, part.part(),
                            null, null, patch(keywords.keywords(), clusterKeywords)));
                }
            }
            store.upsertAll(updates);
            done[0] += page.size();
            progress.update((int) Math.min(total, done[0]), (int) total);
        });

        if (total > 0) {
            progress.update((int) total, (int) total);   // final tick
        }
        log.info("Signatures for " + project + ": " + done[0] + " chunks, "
                + clusterKeywordsById.size() + " clusters, " + stats.vocabularySize() + " terms");
    }

    private Map<String, String> patch(List<String> keywords, String clusterKeywords) {
        Map<String, String> patch = new HashMap<>();
        patch.put(KEYWORDS_FIELD, joined(keywords));
        patch.put(CLUSTER_KEYWORDS_FIELD, clusterKeywords);
        return patch;
    }

    private String joined(List<String> terms) {
        return terms == null || terms.isEmpty() ? null : String.join(",", terms);
    }

    /** The chunk's structural (Leiden) cluster, falling back to its semantic cluster. */
    static String clusterIdOf(VectorChunk chunk) {
        String clusterId = chunk.metadata().get(LEIDEN_CLUSTER_FIELD);
        if (clusterId == null || clusterId.isBlank()) {
            clusterId = chunk.metadata().get(SEMANTIC_CLUSTER_FIELD);
        }
        return clusterId == null || clusterId.isBlank() ? null : clusterId;
    }
}
