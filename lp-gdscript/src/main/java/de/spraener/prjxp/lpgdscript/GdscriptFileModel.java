package de.spraener.prjxp.lpgdscript;

import java.util.List;

/**
 * The shared structural view of a {@code .gd} file, produced by {@link GdscriptStructureScanner}.
 * Consumed by BOTH the chunker (lossless section tiling) and the code-graph builder (nodes/edges),
 * so the two can never disagree about the file's structure.
 *
 * <p>All line numbers are 0-based indices into {@link #lines}; spans are {@code [fromLine, toLine)}.
 */
public final class GdscriptFileModel {

    public final String className;            // class_name value, or null
    public final String fileBaseName;         // e.g. "player.gd"
    public final String extendsRaw;           // raw extends target text, or null
    public final String[] lines;              // raw file lines (CRLF-normalized, trailing empty dropped)
    public final List<Func> funcs;
    public final List<Field> fields;
    public final List<Signal> signals;
    public final List<Import> imports;
    public final List<InnerClass> innerClasses;
    /** Section line ranges for the chunker's lossless tiling (type is a GdscriptCodeSection name). */
    public final List<Section> sections;

    public GdscriptFileModel(String className, String fileBaseName, String extendsRaw, String[] lines,
                             List<Func> funcs, List<Field> fields, List<Signal> signals,
                             List<Import> imports, List<InnerClass> innerClasses,
                             List<Section> sections) {
        this.className = className;
        this.fileBaseName = fileBaseName;
        this.extendsRaw = extendsRaw;
        this.lines = lines;
        this.funcs = funcs;
        this.fields = fields;
        this.signals = signals;
        this.imports = imports;
        this.innerClasses = innerClasses;
        this.sections = sections;
    }

    /** A {@code func}: name + joined signature text + line span (signature line .. last body line). */
    public record Func(String name, String signatureText, int fromLine, int toLine) {}

    /** A {@code var}/{@code const} field: name, declared type text (or null if untyped), raw line text, span. */
    public record Field(String name, String typeText, String rawText, int fromLine, int toLine) {}

    /** A {@code signal} declaration. */
    public record Signal(String name, int fromLine, int toLine) {}

    /** A {@code preload} or {@code load} of a static path. {@code kind} is "preload" or "load". */
    public record Import(String kind, String path, String alias, int fromLine) {}

    /** An inner {@code class X:} block; {@code body} is the nested model of its indented body. */
    public record InnerClass(String name, int fromLine, int toLine, GdscriptFileModel body) {}

    /** A chunker section line range. {@code type} is a {@link GdscriptCodeSection} name. */
    public record Section(String type, int fromLine, int toLine) {}
}
