package de.spraener.prjxp.common.model;

/**
 * Sidecar metadata of one project's vector index: the model (and dimension) the stored vectors
 * were produced with. Written atomically at the end of a successful ingestion run, read by the
 * hub to detect a configuration drift before it silently returns noise.
 *
 * <p>Deliberately separate from {@code semantic-graph-<project>.json}: the semantic graph is an
 * optional enrichment, the embedding model is a correctness invariant.
 */
public record IndexEmbeddingMeta(String model, int dimension, int chunkCount, String timestamp) {
}
