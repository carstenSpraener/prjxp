package de.spraener.prjxp.common.model;

import java.util.Set;

/**
 * Central definitions of MIME sets that the host needs to reason about source material.
 *
 * <p>Prose formats are chunked without a {@link de.spraener.prjxp.common.language.LanguagePack}
 * (e.g. {@code MarkdownChunker}); they therefore have no pack to answer language questions.
 * Any host decision that must keep working for prose — such as whether a chunk is a node
 * of the semantic graph, or whether it is documentation for doc/code edge filtering —
 * references this single set instead of duplicating the literals.
 */
public final class SourceMimes {

    /** Prose formats that are semantic-graph nodes without a Language Pack. */
    public static final Set<String> DOC_MIMES =
            Set.of("text/markdown", "application/pdf", "text/plain");

    private SourceMimes() {
    }
}
