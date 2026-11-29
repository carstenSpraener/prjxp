package de.spraener.prjxp.common.language;

import de.spraener.prjxp.common.model.CodeGraph;

import java.io.File;
import java.nio.file.Path;

/**
 * Builds a code knowledge graph from source files.
 *
 * <p>Lifecycle (host-driven): {@link #beginRun(Path)} once, {@link #process(File)} per
 * matching file during the pre-walk, {@link #build()} after the walk. The host weights
 * and merges the raw graphs of all language packs; a builder must not rate nodes itself.
 *
 * <p>Optional capability: a pack that cannot build a graph returns
 * {@link java.util.Optional#empty()} from {@link LanguagePack#codeGraph()}.
 */
public interface CodeGraphBuilder {

    boolean matches(File f);

    /** Starts a run; {@code projectRoot} is used for project-relative file paths. */
    void beginRun(Path projectRoot);

    void process(File f);

    CodeGraph build();
}
