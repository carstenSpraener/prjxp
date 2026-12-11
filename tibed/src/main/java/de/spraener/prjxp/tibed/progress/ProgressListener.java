package de.spraener.prjxp.tibed.progress;

/**
 * Reports coarse progress of a long-running batch as (done, total) pairs.
 * Implementations must be cheap and thread-safe where the batch reports from
 * multiple threads; a {@code null} listener is always tolerated and treated
 * as {@link #NOOP}.
 */
@FunctionalInterface
public interface ProgressListener {

    /** No-op listener for callers that do not care about progress. */
    ProgressListener NOOP = (done, total) -> { };

    /**
     * @param done  units completed so far
     * @param total total units of the current scope (must be &gt; 0)
     */
    void update(int done, int total);
}
