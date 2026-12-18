package de.spraener.prjxp.common.model;

/**
 * Calibration metadata written by tibed and read by the semantic graph views.
 *
 * <p>{@code boilerplateMinFiles} is the suppression threshold that was in effect when the
 * graph was built; {@code boilerplateExcluded} counts the chunks removed from the graph
 * because their normalized text is shared across that many files. Both are 0 on sidecars
 * written before boilerplate suppression existed.
 */
public record SemanticGraphSidecar(String model, double gamma, double threshold,
                                   int k, boolean mutual, int chunkCount,
                                   int boilerplateMinFiles, int boilerplateExcluded,
                                   String timestamp) {}
