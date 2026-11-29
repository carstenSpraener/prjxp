package de.spraener.prjxp.common.language;

import de.spraener.prjxp.common.model.CodeGraph;

import java.io.File;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Builds a code knowledge graph from source files.
 *
 * <p>Two-phase, mirroring the chunker's pre-walk/post-walk split; the host drives the run:
 * <ul>
 *   <li>{@link #beginRun(Path)} — called once at run start with the project root
 *       (used to compute relative file paths); clears accumulated state.</li>
 *   <li>{@link #process(File)} — called per matching file during the pre-walk; parses the
 *       AST and accumulates nodes and edges.</li>
 *   <li>{@link #build()} — called after the walk; finalizes and returns the graph
 *       (unrated — ratings are applied by the host).</li>
 * </ul>
 *
 * <p>Optional capability: a language pack that cannot build a graph returns
 * {@link java.util.Optional#empty()} from {@link LanguagePack#codeGraph()}.
 */
public interface CodeGraphBuilder {

    /** Whether this builder handles the given file (language dispatch). */
    boolean matches(File f);

    /**
     * Clears accumulated state for a new run.
     *
     * @deprecated Übergangsbrücke; Implementierungen sollen {@link #beginRun(Path)} überschreiben.
     */
    @Deprecated
    default void beginRun() { }

    /** Startet einen Lauf; {@code projectRoot} dient zur Berechnung relativer Dateipfade. */
    default void beginRun(Path projectRoot) { beginRun(); }

    /** Parses the file's AST and accumulates nodes/edges. */
    void process(File f);

    /** Finalizes and returns the accumulated graph (unrated). */
    CodeGraph build();

    /**
     * The built and weighted graph after the pre-walk, or empty before {@link #build()}
     * has completed / when no weighting ran. Lets the main walk attach ratings to chunks.
     *
     * @deprecated Gewichtung wandert in den Host; wird in Phase 04 entfernt.
     */
    @Deprecated
    default Optional<CodeGraph> weightedGraph() { return Optional.empty(); }
}
