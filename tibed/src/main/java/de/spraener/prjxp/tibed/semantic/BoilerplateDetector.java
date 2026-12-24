package de.spraener.prjxp.tibed.semantic;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.lucene.VectorChunk;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Detects boilerplate chunks: text that is byte-identical (after whitespace normalization)
 * in at least {@code minFiles} distinct files — page preambles, generated headers, license
 * blocks. Such chunks have near-identical embeddings and would otherwise form large,
 * topic-less clusters in the semantic graph, so they are excluded from it.
 *
 * <p>This is a structural rule, not a project-specific one. Blank or {@code null} content is
 * never suppressed and never counted. A missing file name counts as one shared "unknown"
 * file, so chunks without a file can never trigger suppression on their own.
 *
 * <p>The enrichment batch collects the fingerprints in a streaming pass over the index
 * ({@link #index(int)}) instead of holding every chunk; {@link #filter(List, int)} stays as the
 * in-memory convenience used by tests and small callers.
 */
@Component
public class BoilerplateDetector {

    /**
     * @param graphInput       the input without the suppressed chunks, in original order
     * @param excludedChunks   number of suppressed chunks
     * @param distinctFingerprints number of distinct boilerplate texts (normalized)
     * @param excludedFiles    number of distinct files the suppressed chunks come from
     */
    public record Result(List<VectorChunk> graphInput, int excludedChunks,
                         int distinctFingerprints, int excludedFiles) {}

    /** An empty index for {@code minFiles <= 0}, otherwise a collector for one streaming pass. */
    public BoilerplateIndex index(int minFiles) {
        return BoilerplateIndex.create(Math.max(0, minFiles));
    }

    /**
     * Filters {@code input} to the chunks that belong in the semantic graph.
     *
     * @param input    the graph input (already limited to prose chunks and class frames)
     * @param minFiles a fingerprint qualifies as boilerplate when it occurs in at least this
     *                 many distinct files; {@code <= 0} disables the suppression
     */
    public Result filter(List<VectorChunk> input, int minFiles) {
        if (minFiles <= 0) {
            return new Result(input, 0, 0, 0);
        }

        BoilerplateIndex index = index(minFiles);
        for (VectorChunk chunk : input) {
            index.add(chunk.content(), fileOf(chunk));
        }
        if (index.isEmpty()) {
            return new Result(input, 0, 0, 0);
        }

        List<VectorChunk> kept = new ArrayList<>(input.size());
        int excludedChunks = 0;
        for (VectorChunk chunk : input) {
            if (index.isBoilerplate(chunk.content())) {
                excludedChunks++;
            } else {
                kept.add(chunk);
            }
        }
        return new Result(kept, excludedChunks, index.distinctFingerprints(), index.excludedFiles());
    }

    private static String fileOf(VectorChunk chunk) {
        return chunk.metadata() == null ? null : chunk.metadata().get(PxChunk.PXCHUNK_FILE);
    }
}
