package de.spraener.prjxp.lucene;

import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.retrieval.QueryKeywords;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.PostingsEnum;
import org.apache.lucene.index.StoredFields;
import org.apache.lucene.index.Terms;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreMode;
import org.apache.lucene.search.Weight;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.FixedBitSet;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Deterministic, LLM-free signatures for chunks and clusters (paper §3.3): the top terms of a
 * chunk are computed with TF-IDF, the top terms of a cluster with class-based TF-IDF. Both are
 * derived from the inverted index statistics of Apache Lucene only — no embeddings, no LLM.
 *
 * <p><b>Streaming:</b> {@link #stats} collects the document frequencies and the per-cluster
 * frequencies in one term-major pass (both vocabulary/cluster bounded). The per-chunk keywords
 * are then produced document by document in {@link #signChunksPaged}, re-analysing the stored
 * {@code content} with the same {@link StandardAnalyzer} the index uses. Nothing is held per
 * chunk, so the layer works on a corpus of any size.
 */
public class TfIdfSigner {

    /** topN = number of returned terms, minTermLength = shortest accepted term length. */
    public record SignerConfig(int topN, int minTermLength) {
        public static SignerConfig defaults() {
            return new SignerConfig(8, 3);
        }
    }

    /** One Lucene document of a chunk: the identity to patch plus its part number. */
    public record ChunkPart(String nodeId, int part) {}

    /** Keywords of one logical chunk, all parts aggregated, plus the documents to patch. */
    public record ChunkKeywords(String chunkId, String clusterId, List<ChunkPart> parts,
                                List<String> keywords) {}

    private static final String CONTENT_FIELD = "content";
    private static final String CLUSTER_ID_FIELD =
            PxChunk.PXCHUNK_METADATA + "." + de.spraener.prjxp.common.graph.GraphMetadata.SEMANTIC_CLUSTER_ID;
    private static final String LEIDEN_CLUSTER_FIELD =
            PxChunk.PXCHUNK_METADATA + "." + de.spraener.prjxp.common.graph.GraphMetadata.LEIDEN_CLUSTER_ID;

    /** Canonical EN/DE stopword list, shared with the keyword extractor (Phase 03). */
    private static final Set<String> STOPWORDS = QueryKeywords.STOPWORDS;

    private static final Comparator<ScoredTerm> RANKING =
            Comparator.comparingDouble(ScoredTerm::score).reversed()
                    .thenComparing(ScoredTerm::term);

    private record ScoredTerm(String term, double score) {}

    private final SignerConfig config;
    private final Analyzer analyzer = new StandardAnalyzer();

    public TfIdfSigner(SignerConfig config) {
        this.config = config == null ? SignerConfig.defaults() : config;
    }

    /**
     * Term statistics of one project: document frequencies (vocabulary-bounded) and term
     * frequencies per cluster. One term-major pass over the inverted index.
     */
    public SignatureStats stats(LuceneEmbeddingStore store, String project) throws IOException {
        SignatureStats.Builder builder = new SignatureStats.Builder();
        IndexSearcher searcher = store.getSearcher();
        try {
            Query projectQuery = LuceneFilterConverter.convert(
                    new IsEqualTo(PxChunk.PXCHUNK_PROJECT, project));
            Weight weight = searcher.createWeight(
                    searcher.rewrite(projectQuery), ScoreMode.COMPLETE_NO_SCORES, 1f);
            StoredFields storedFields = searcher.storedFields();

            for (LeafReaderContext leafContext : searcher.getIndexReader().leaves()) {
                LeafReader leaf = leafContext.reader();
                FixedBitSet matches = FilterDocs.matchingDocs(weight, leafContext);
                int matchedDocs = matches.cardinality();
                if (matchedDocs == 0) {
                    continue;
                }
                builder.addDocuments(matchedDocs);

                Terms terms = leaf.terms(CONTENT_FIELD);
                if (terms == null) {
                    continue;
                }

                String[] clusterByDoc = new String[leaf.maxDoc()];
                TermsEnum termsEnum = terms.iterator();
                PostingsEnum postings = null;
                for (BytesRef term = termsEnum.next(); term != null; term = termsEnum.next()) {
                    String termText = term.utf8ToString();
                    if (!isSignificant(termText)) {
                        continue;
                    }
                    postings = termsEnum.postings(postings, PostingsEnum.FREQS);
                    int documentFrequency = 0;
                    for (int docId = postings.nextDoc();
                         docId != DocIdSetIterator.NO_MORE_DOCS;
                         docId = postings.nextDoc()) {
                        if (!matches.get(docId)) {
                            continue;
                        }
                        documentFrequency++;
                        String clusterId = clusterByDoc[docId];
                        if (clusterId == null) {
                            String found = clusterIdOf(storedFields.document(leafContext.docBase + docId));
                            clusterId = found == null ? "" : found;   // "" = cached "no cluster"
                            clusterByDoc[docId] = clusterId;
                        }
                        if (!clusterId.isEmpty()) {
                            builder.addClusterTerm(clusterId, termText, postings.freq());
                        }
                    }
                    if (documentFrequency > 0) {
                        builder.addDocumentFrequency(termText, documentFrequency);
                    }
                }
            }
            return builder.build();
        } finally {
            store.releaseSearcher(searcher);
        }
    }

    /** Top c-TF-IDF terms per cluster, computed from the collected statistics (no extra scan). */
    public Map<String, List<String>> signClusters(SignatureStats stats) {
        Map<String, List<String>> signatures = new LinkedHashMap<>();
        if (stats == null || stats.tfByCluster().isEmpty()) {
            return signatures;
        }
        Map<String, Integer> documentFrequencyByCluster = stats.clusterDocumentFrequency();
        int clusterCount = stats.tfByCluster().size();
        for (Map.Entry<String, Map<String, Integer>> cluster : stats.tfByCluster().entrySet()) {
            List<ScoredTerm> scored = new ArrayList<>(cluster.getValue().size());
            for (Map.Entry<String, Integer> termFrequency : cluster.getValue().entrySet()) {
                scored.add(new ScoredTerm(termFrequency.getKey(),
                        tfIdf(termFrequency.getValue(), clusterCount,
                                documentFrequencyByCluster.getOrDefault(termFrequency.getKey(), 0))));
            }
            signatures.put(cluster.getKey(), topTerms(scored));
        }
        return signatures;
    }

    /**
     * Top TF-IDF terms per logical chunk, produced page by page. Documents of the same chunk
     * (parts) are aggregated: the signer waits until the chunk id changes, so a chunk whose
     * parts straddle a page boundary is still summed correctly.
     */
    public void signChunksPaged(LuceneEmbeddingStore store, String project, SignatureStats stats,
                                int pageSize, Consumer<List<ChunkKeywords>> consumer) throws IOException {
        int page = Math.max(1, pageSize);
        List<ChunkKeywords> buffer = new ArrayList<>(Math.min(page, 512));
        Pending pending = new Pending();

        store.streamStoredChunks(new IsEqualTo(PxChunk.PXCHUNK_PROJECT, project), batch -> {
            for (VectorChunk chunk : batch) {
                String chunkId = chunk.id();
                if (chunkId == null || chunkId.isBlank()) {
                    continue;
                }
                if (pending.chunkId != null && !pending.chunkId.equals(chunkId)) {
                    emit(pending, stats, buffer, consumer, page);
                }
                if (!chunkId.equals(pending.chunkId)) {
                    pending.start(chunkId, clusterIdOf(chunk));
                }
                pending.parts.add(new ChunkPart(chunk.nodeId(), chunk.part()));
                accumulateTerms(chunk.content(), pending.terms);
            }
        });
        if (pending.chunkId != null) {
            emit(pending, stats, buffer, consumer, page);
        }
        if (!buffer.isEmpty()) {
            consumer.accept(new ArrayList<>(buffer));
        }
    }

    /**
     * Legacy API: all chunk keywords as one map (chunk id → terms). Kept for callers and tests;
     * the batch uses {@link #signChunksPaged} so nothing is buffered for the whole project.
     */
    public Map<String, List<String>> signChunks(LuceneEmbeddingStore store, String project) throws IOException {
        SignatureStats stats = stats(store, project);
        Map<String, List<String>> signatures = new TreeMap<>();
        signChunksPaged(store, project, stats, 4_096,
                page -> page.forEach(keywords -> signatures.put(keywords.chunkId(), keywords.keywords())));
        return signatures;
    }

    /**
     * Legacy API: cluster signatures from an explicit cluster → chunk-id mapping (the batch
     * derives the clusters from the chunk metadata instead). Every requested cluster id appears
     * in the result — a cluster without significant terms maps to an empty list, like before.
     */
    public Map<String, List<String>> signClusters(LuceneEmbeddingStore store, String project,
                                                  Map<String, List<String>> clusterToChunkIds) throws IOException {
        Map<String, List<String>> signatures = new LinkedHashMap<>();
        if (clusterToChunkIds == null || clusterToChunkIds.isEmpty()) {
            return signatures;
        }
        Set<String> requestedChunks = new java.util.HashSet<>();
        for (List<String> chunkIds : clusterToChunkIds.values()) {
            if (chunkIds != null) {
                requestedChunks.addAll(chunkIds);
            }
        }
        Map<String, Map<String, Integer>> termsByChunk = chunkTerms(store, project, requestedChunks);

        Map<String, Map<String, Integer>> tfByCluster = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> cluster : clusterToChunkIds.entrySet()) {
            Map<String, Integer> clusterTerms = new LinkedHashMap<>();
            if (cluster.getValue() != null) {
                for (String chunkId : cluster.getValue()) {
                    Map<String, Integer> chunkTerms = termsByChunk.get(chunkId);
                    if (chunkTerms == null) {
                        continue;
                    }
                    chunkTerms.forEach((term, tf) -> clusterTerms.merge(term, tf, Integer::sum));
                }
            }
            tfByCluster.put(cluster.getKey(), clusterTerms);
        }

        int clusterCount = tfByCluster.size();
        Map<String, Integer> documentFrequencyByCluster = new LinkedHashMap<>();
        for (Map<String, Integer> clusterTerms : tfByCluster.values()) {
            for (String term : clusterTerms.keySet()) {
                documentFrequencyByCluster.merge(term, 1, Integer::sum);
            }
        }
        for (Map.Entry<String, Map<String, Integer>> cluster : tfByCluster.entrySet()) {
            List<ScoredTerm> scored = new ArrayList<>(cluster.getValue().size());
            for (Map.Entry<String, Integer> termFrequency : cluster.getValue().entrySet()) {
                scored.add(new ScoredTerm(termFrequency.getKey(),
                        tfIdf(termFrequency.getValue(), clusterCount,
                                documentFrequencyByCluster.getOrDefault(termFrequency.getKey(), 0))));
            }
            signatures.put(cluster.getKey(), topTerms(scored));
        }
        return signatures;
    }

    /**
     * Term frequencies of the given chunk ids only — bounded by the caller's request, used by the
     * legacy cluster API. Documents of one chunk are summed, exactly like the paged pass.
     */
    private Map<String, Map<String, Integer>> chunkTerms(LuceneEmbeddingStore store, String project,
                                                         Set<String> chunkIds) throws IOException {
        Map<String, Map<String, Integer>> terms = new LinkedHashMap<>();
        if (chunkIds.isEmpty()) {
            return terms;
        }
        store.streamStoredChunks(new IsEqualTo(PxChunk.PXCHUNK_PROJECT, project), batch -> {
            for (VectorChunk chunk : batch) {
                if (chunk.id() == null || !chunkIds.contains(chunk.id())) {
                    continue;
                }
                accumulateTerms(chunk.content(), terms.computeIfAbsent(chunk.id(), key -> new LinkedHashMap<>()));
            }
        });
        return terms;
    }

    /** The chunk currently being accumulated: its id, cluster, terms and documents. */
    private static final class Pending {
        private String chunkId;
        private String clusterId;
        private final Map<String, Integer> terms = new LinkedHashMap<>();
        private final List<ChunkPart> parts = new ArrayList<>();

        private void start(String chunkId, String clusterId) {
            this.chunkId = chunkId;
            this.clusterId = clusterId;
            this.terms.clear();
            this.parts.clear();
        }
    }

    private void emit(Pending pending, SignatureStats stats, List<ChunkKeywords> buffer,
                      Consumer<List<ChunkKeywords>> consumer, int page) {
        List<String> keywords = keywordsOf(pending.terms, stats);
        buffer.add(new ChunkKeywords(pending.chunkId, pending.clusterId,
                new ArrayList<>(pending.parts), keywords));
        pending.start(null, null);
        if (buffer.size() >= page) {
            consumer.accept(new ArrayList<>(buffer));
            buffer.clear();
        }
    }

    /** Cluster id of one stored chunk (structural cluster wins over the semantic one). */
    private static String clusterIdOf(VectorChunk chunk) {
        Map<String, String> metadata = chunk.metadata();
        if (metadata == null) {
            return null;
        }
        String clusterId = metadata.get(LEIDEN_CLUSTER_FIELD);
        if (clusterId == null || clusterId.isBlank()) {
            clusterId = metadata.get(CLUSTER_ID_FIELD);
        }
        return clusterId == null || clusterId.isBlank() ? null : clusterId;
    }

    private List<String> keywordsOf(Map<String, Integer> termFrequencies, SignatureStats stats) {
        if (termFrequencies.isEmpty()) {
            return List.of();
        }
        List<ScoredTerm> scored = new ArrayList<>(termFrequencies.size());
        for (Map.Entry<String, Integer> termFrequency : termFrequencies.entrySet()) {
            scored.add(new ScoredTerm(termFrequency.getKey(),
                    tfIdf(termFrequency.getValue(), stats.documentCount(),
                            stats.documentFrequency(termFrequency.getKey()))));
        }
        return topTerms(scored);
    }

    /** Counts the significant terms of one document, exactly like the index analysed it. */
    private void accumulateTerms(String content, Map<String, Integer> termFrequencies) {
        if (content == null || content.isEmpty()) {
            return;
        }
        try (TokenStream tokens = analyzer.tokenStream(CONTENT_FIELD, content)) {
            CharTermAttribute termAttribute = tokens.addAttribute(CharTermAttribute.class);
            tokens.reset();
            while (tokens.incrementToken()) {
                String term = termAttribute.toString();
                if (isSignificant(term)) {
                    termFrequencies.merge(term, 1, Integer::sum);
                }
            }
            tokens.end();
        } catch (IOException e) {
            // A stored string cannot fail to tokenize; treat it as having no terms.
        }
    }

    /** The document's cluster: the structural (Leiden) cluster wins over the semantic one. */
    private static String clusterIdOf(org.apache.lucene.document.Document document) {
        String clusterId = document.get(LEIDEN_CLUSTER_FIELD);
        if (clusterId == null || clusterId.isBlank()) {
            clusterId = document.get(CLUSTER_ID_FIELD);
        }
        return clusterId == null || clusterId.isBlank() ? null : clusterId;
    }

    /**
     * Paper formula: {@code score(t, d) = tf(t,d) * (1 + log((N + 1) / (df(t) + 1)))}.
     */
    private static double tfIdf(int termFrequency, int documentCount, int documentFrequency) {
        return termFrequency * (1.0 + Math.log((documentCount + 1.0) / (documentFrequency + 1.0)));
    }

    private List<String> topTerms(List<ScoredTerm> scored) {
        int limit = Math.max(0, config.topN());
        if (limit == 0 || scored.isEmpty()) {
            return List.of();
        }
        scored.sort(RANKING);
        List<String> terms = new ArrayList<>(Math.min(limit, scored.size()));
        for (int i = 0; i < scored.size() && i < limit; i++) {
            terms.add(scored.get(i).term());
        }
        return terms;
    }

    private boolean isSignificant(String term) {
        return term.length() >= config.minTermLength() && !STOPWORDS.contains(term);
    }
}
