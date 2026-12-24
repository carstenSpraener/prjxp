package de.spraener.prjxp.lucene;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Index statistics for the TF-IDF signature layer, collected in one term-major pass.
 * <p>
 * The signer used to keep the term frequencies of <b>every chunk</b> in the heap
 * ({@code Map<chunkId, Map<term, tf>>}) — for a large corpus that is the same order of
 * magnitude as the vectors themselves. What the signatures actually need is much smaller:
 * the document frequency per term (vocabulary-bounded) and, for the cluster signatures, the
 * term frequencies per cluster. The per-chunk frequencies are recomputed chunk by chunk while
 * the keywords are written (see {@link TfIdfSigner#signChunksPaged}).
 */
public final class SignatureStats {

    private final Map<String, Integer> dfByTerm;
    private final Map<String, Map<String, Integer>> tfByCluster;
    private final int documentCount;

    SignatureStats(Map<String, Integer> dfByTerm, Map<String, Map<String, Integer>> tfByCluster,
                   int documentCount) {
        this.dfByTerm = dfByTerm;
        this.tfByCluster = tfByCluster;
        this.documentCount = documentCount;
    }

    /** Document frequency of one significant term (0 when it was filtered out). */
    public int documentFrequency(String term) {
        return dfByTerm.getOrDefault(term, 0);
    }

    /** Number of live documents (not chunks) of the project. */
    public int documentCount() {
        return documentCount;
    }

    /** Number of distinct significant terms — the vocabulary size, for logging and tests. */
    public int vocabularySize() {
        return dfByTerm.size();
    }

    /** Term frequencies per cluster id, in first-seen order. */
    public Map<String, Map<String, Integer>> tfByCluster() {
        return tfByCluster;
    }

    /**
     * The c-TF-IDF input: each cluster is one pseudo-document, its document frequency is the
     * number of clusters that contain the term.
     */
    public Map<String, Integer> clusterDocumentFrequency() {
        Map<String, Integer> byTerm = new LinkedHashMap<>();
        for (Map<String, Integer> clusterTerms : tfByCluster.values()) {
            for (String term : clusterTerms.keySet()) {
                byTerm.merge(term, 1, Integer::sum);
            }
        }
        return byTerm;
    }

    /** Package-private builder used by {@link TfIdfSigner}. */
    static final class Builder {
        private final Map<String, Integer> dfByTerm = new LinkedHashMap<>();
        private final Map<String, Map<String, Integer>> tfByCluster = new LinkedHashMap<>();
        private int documentCount;

        void addDocuments(int count) {
            documentCount += count;
        }

        void addDocumentFrequency(String term, int frequency) {
            dfByTerm.merge(term, frequency, Integer::sum);
        }

        void addClusterTerm(String clusterId, String term, int frequency) {
            tfByCluster.computeIfAbsent(clusterId, key -> new LinkedHashMap<>())
                    .merge(term, frequency, Integer::sum);
        }

        SignatureStats build() {
            return new SignatureStats(dfByTerm, tfByCluster, documentCount);
        }
    }
}
