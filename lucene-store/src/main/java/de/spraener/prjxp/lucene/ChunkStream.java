package de.spraener.prjxp.lucene;

/**
 * Helpers for the streaming chunk readers in {@link LuceneEmbeddingStore}.
 * <p>
 * The enrichment batch used to materialize every chunk of a project in one list; on a large
 * corpus that is several GB before anything is computed. The streaming readers hand out
 * fixed-size batches instead, so only one batch is alive at a time.
 */
final class ChunkStream {

    /**
     * Chunks per batch. Small enough to stay irrelevant for the heap, large enough that the
     * per-batch overhead (stored-field reads, callback) disappears.
     */
    static final int BATCH_SIZE = 2_048;

    private ChunkStream() {
    }

    /**
     * 64-bit identity hash of {@code (project, id, part)} — the same tuple
     * {@link VectorChunk#nodeIdFor}/{@code deduplicateByIdentity} use, without the String.
     * <p>
     * FNV-1a over UTF-16 chars plus the part number. Collisions are possible in principle,
     * but with {@code n} chunks the birthday bound is {@code n²/2⁶⁵}: below 1e-5 for 10 million
     * chunks. A collision suppresses one chunk instead of corrupting the index, which is the
     * failure mode we want for a duplicate guard.
     */
    static long identityHash(String project, String id, int part) {
        long hash = 0xcbf29ce484222325L;
        hash = mix(hash, project);
        hash = mix(hash, id);
        hash ^= Integer.toUnsignedLong(part);
        return hash * 0x100000001b3L;
    }

    private static long mix(long hash, String value) {
        long result = hash;
        if (value != null) {
            for (int i = 0; i < value.length(); i++) {
                result ^= value.charAt(i);
                result *= 0x100000001b3L;
            }
        }
        return result;
    }
}
