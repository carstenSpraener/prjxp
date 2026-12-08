package de.spraener.prjxp.lpgdscript;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Parses a {@code .gd} file into a {@link GdscriptFileModel}. Line/indentation-based (no parser):
 * statements are detected by indentation and classified by their first keyword, exactly as the
 * chunker did before this extraction. Shared by the chunker and the code-graph builder.
 */
public final class GdscriptStructureScanner {

    /** Scans the file; an unreadable file yields an empty model (the chunker falls back to rawFile). */
    public GdscriptFileModel scan(File f) {
        String text;
        try {
            text = Files.readString(f.toPath(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return emptyModel(f.getName());
        }
        return scan(text, f.getName());
    }

    /** Scans already-read text. Package-visible for tests. */
    GdscriptFileModel scan(String text, String fileBaseName) {
        return scanLines(toLines(text), fileBaseName, 0);
    }

    private GdscriptFileModel scanLines(String[] lines, String fileBaseName, int baseIndent) {
        String className = findTopLevelClassName(lines, baseIndent);
        String extendsRaw = findTopLevelExtends(lines, baseIndent);

        List<Statement> statements = parseStatements(lines, baseIndent);
        List<GdscriptFileModel.Func> funcs = new ArrayList<>();
        List<GdscriptFileModel.Field> fields = new ArrayList<>();
        List<GdscriptFileModel.Signal> signals = new ArrayList<>();
        List<GdscriptFileModel.Import> imports = new ArrayList<>();
        List<GdscriptFileModel.InnerClass> innerClasses = new ArrayList<>();

        for (Statement st : statements) {
            switch (st.kind) {
                case FUNC -> funcs.add(new GdscriptFileModel.Func(
                        parseFuncName(lines[st.from]), signatureText(lines, st.from, st.to), st.from, st.to));
                case FIELDS -> {
                    GdscriptFileModel.Field field = parseField(lines[st.from], st.from, st.to);
                    if (field != null) {
                        fields.add(field);
                    } else {
                        GdscriptFileModel.Signal signal = parseSignal(lines[st.from], st.from, st.to);
                        if (signal != null) {
                            signals.add(signal);
                        } else {
                            GdscriptFileModel.Import import_ = parseImport(lines[st.from], st.from);
                            if (import_ != null) {
                                imports.add(import_);
                            }
                        }
                    }
                }
                case MISC -> {
                    // `load` lines are classified MISC by {@link #classify}; still capture them as imports
                    GdscriptFileModel.Import import_ = parseImport(lines[st.from], st.from);
                    if (import_ != null) {
                        imports.add(import_);
                    }
                }
                case INNER_CLASS -> {
                    String name = parseClassName(lines[st.from]);
                    String[] body = Arrays.copyOfRange(lines, st.from + 1, st.to);
                    GdscriptFileModel bodyModel = scanLines(body, fileBaseName, minIndent(body));
                    innerClasses.add(new GdscriptFileModel.InnerClass(name, st.from, st.to, bodyModel));
                }
                case HEADER, DOC -> { /* no element */ }
            }
        }

        List<GdscriptFileModel.Section> sections = partition(lines, baseIndent);
        return new GdscriptFileModel(className, fileBaseName, extendsRaw, lines,
                funcs, fields, signals, imports, innerClasses, sections);
    }

    private static GdscriptFileModel emptyModel(String fileBaseName) {
        return new GdscriptFileModel(null, fileBaseName, null, new String[0],
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }

    // ------------------------------------------------------------------
    // Partitioning (moved from GdscriptCodeChunker)
    // ------------------------------------------------------------------

    /**
     * Tiles the lines into the final section ranges (header/fields/func/funcDoc/misc), expanding
     * {@code class X:} blocks into their inner sections — the same tiling the chunker emitted before.
     */
    private List<GdscriptFileModel.Section> partition(String[] lines, int baseIndent) {
        List<Statement> statements = parseStatements(lines, baseIndent);
        List<GdscriptFileModel.Section> sections = new ArrayList<>();
        boolean preamble = true;

        for (int si = 0; si < statements.size(); si++) {
            Statement st = statements.get(si);
            Statement next = si + 1 < statements.size() ? statements.get(si + 1) : null;
            switch (st.kind) {
                case HEADER -> {
                    if (preamble) {
                        mergeOrAdd(sections, GdscriptCodeSection.HEADER, st.from, st.to);
                    } else {
                        addSection(sections, GdscriptCodeSection.MISC, st.from, st.to);
                    }
                }
                case DOC -> {
                    if (next != null && next.kind == StmtKind.FUNC) {
                        addSection(sections, GdscriptCodeSection.FUNC_DOC, st.from, st.to);
                        preamble = false;
                    } else if (preamble) {
                        mergeOrAdd(sections, GdscriptCodeSection.HEADER, st.from, st.to);
                    } else if (next != null && next.kind == StmtKind.FIELDS) {
                        mergeOrAdd(sections, GdscriptCodeSection.FIELDS, st.from, st.to);
                    } else {
                        addSection(sections, GdscriptCodeSection.MISC, st.from, st.to);
                    }
                }
                case FIELDS -> {
                    preamble = false;
                    mergeOrAdd(sections, GdscriptCodeSection.FIELDS, st.from, st.to);
                }
                case FUNC -> {
                    preamble = false;
                    addSection(sections, GdscriptCodeSection.FUNC, st.from, st.to);
                }
                case INNER_CLASS -> {
                    preamble = false;
                    addSection(sections, GdscriptCodeSection.INNER_CLASS, st.from, st.to);
                }
                case MISC -> {
                    preamble = false;
                    mergeOrAdd(sections, GdscriptCodeSection.MISC, st.from, st.to);
                }
            }
        }

        List<GdscriptFileModel.Section> result = new ArrayList<>();
        for (GdscriptFileModel.Section s : sections) {
            if (s.type().equals(GdscriptCodeSection.INNER_CLASS.getName())) {
                result.addAll(expandInnerClass(s, lines));
            } else {
                result.add(s);
            }
        }
        return result;
    }

    /** Expands a {@code class X:} block into its own header/fields/func sections. */
    private List<GdscriptFileModel.Section> expandInnerClass(GdscriptFileModel.Section s, String[] lines) {
        int from = s.fromLine();
        int to = s.toLine();

        String[] body = Arrays.copyOfRange(lines, from + 1, to);
        int bodyBase = minIndent(body);
        List<GdscriptFileModel.Section> inner = partition(body, bodyBase);

        for (int i = 0; i < inner.size(); i++) {
            GdscriptFileModel.Section is = inner.get(i);
            inner.set(i, new GdscriptFileModel.Section(is.type(), is.fromLine() + from + 1, is.toLine() + from + 1));
        }

        boolean hasHeader = false;
        for (int i = 0; i < inner.size(); i++) {
            GdscriptFileModel.Section is = inner.get(i);
            if (is.type().equals(GdscriptCodeSection.HEADER.getName())) {
                // the `class X:` line becomes the first header line
                inner.set(i, new GdscriptFileModel.Section(is.type(), from, is.toLine()));
                hasHeader = true;
                break;
            }
        }
        if (!hasHeader) {
            inner.add(0, new GdscriptFileModel.Section(GdscriptCodeSection.HEADER.getName(), from, from + 1));
        }
        return inner;
    }

    /** Walks the lines, grouping them into statements (start + block continuation). */
    private List<Statement> parseStatements(String[] lines, int baseIndent) {
        List<Statement> statements = new ArrayList<>();
        int i = 0;
        int n = lines.length;
        while (i < n) {
            if (isTopLevelStart(lines[i], baseIndent)) {
                int from = i;
                boolean inEnum = isEnumStart(lines[from]);
                int braceDepth = inEnum ? braceDelta(lines[from]) : 0;
                i++;
                while (i < n) {
                    String l = lines[i];
                    boolean unbalanced = inEnum && braceDepth > 0;
                    if (!isBlockContinuation(l, baseIndent) && !unbalanced) {
                        break;
                    }
                    braceDepth += braceDelta(l);
                    i++;
                }
                statements.add(new Statement(classify(lines[from]), from, i));
            } else {
                // A run of lines that belong to no statement (leading blanks / strays):
                // keep them as MISC so the tiling stays lossless.
                int from = i;
                i++;
                while (i < n && !isTopLevelStart(lines[i], baseIndent)) {
                    i++;
                }
                statements.add(new Statement(StmtKind.MISC, from, i));
            }
        }
        return statements;
    }

    private static void addSection(List<GdscriptFileModel.Section> sections, GdscriptCodeSection type, int from, int to) {
        sections.add(new GdscriptFileModel.Section(type.getName(), from, to));
    }

    private static void mergeOrAdd(List<GdscriptFileModel.Section> sections, GdscriptCodeSection type, int from, int to) {
        if (!sections.isEmpty()) {
            GdscriptFileModel.Section prev = sections.get(sections.size() - 1);
            if (prev.type().equals(type.getName()) && prev.toLine() == from) {
                sections.set(sections.size() - 1, new GdscriptFileModel.Section(prev.type(), prev.fromLine(), to));
                return;
            }
        }
        addSection(sections, type, from, to);
    }

    // ------------------------------------------------------------------
    // Line / statement helpers (moved from GdscriptCodeChunker)
    // ------------------------------------------------------------------

    /**
     * Splits the text into lines (CRLF-safe). The trailing empty element produced by
     * {@code split(-1)} when the file ends with a newline is an artifact, not a real
     * line; it is dropped so that rejoining the chunk contents reproduces the file
     * byte-for-byte. Package-visible: the chunker's raw fallback reuses it.
     */
    static String[] toLines(String text) {
        String[] lines = text.split("\r?\n", -1);
        if (lines.length > 0 && lines[lines.length - 1].isEmpty()) {
            lines = Arrays.copyOf(lines, lines.length - 1);
        }
        return lines;
    }

    /**
     * Replaces the contents of {@code #} comments and {@code "…"}/{@code '…'} string literals with
     * spaces (length-preserving, so all indices/indentation stay aligned). Used for <em>detection</em>
     * only: keywords inside comments or strings must be invisible to the structural scan, while the
     * original line is kept for {@code content}/{@code rawText}/{@code signatureText}.
     */
    static String maskCommentsAndStrings(String line) {
        char[] a = line.toCharArray();
        boolean inS = false, inD = false;
        for (int i = 0; i < a.length; i++) {
            char c = a[i];
            if (inS) {
                if (c == '\'') inS = false;
                a[i] = ' ';
            } else if (inD) {
                if (c == '"') inD = false;
                a[i] = ' ';
            } else if (c == '\'') {
                inS = true;
                a[i] = ' ';
            } else if (c == '"') {
                inD = true;
                a[i] = ' ';
            } else if (c == '#') {
                Arrays.fill(a, i, a.length, ' ');   // rest of line is a comment
                break;
            }
        }
        return new String(a);
    }

    private static boolean isBlank(String l) {
        return l.trim().isEmpty();
    }

    private static int indent(String l) {
        if (isBlank(l)) {
            return 0;
        }
        int i = 0;
        while (i < l.length() && (l.charAt(i) == ' ' || l.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }

    private static boolean isTopLevelStart(String l, int baseIndent) {
        return !isBlank(l) && indent(l) == baseIndent;
    }

    private static boolean isBlockContinuation(String l, int baseIndent) {
        return isBlank(l) || indent(l) > baseIndent;
    }

    private static int minIndent(String[] lines) {
        int min = 0;
        boolean found = false;
        for (String l : lines) {
            if (!isBlank(l)) {
                int ind = indent(l);
                if (!found || ind < min) {
                    min = ind;
                    found = true;
                }
            }
        }
        return found ? min : 0;
    }

    private static String findTopLevelClassName(String[] lines, int baseIndent) {
        for (String l : lines) {
            if (indent(l) == baseIndent) {
                String t = maskCommentsAndStrings(l).trim();
                if (t.startsWith("class_name")) {
                    return l.trim().substring("class_name".length()).trim();
                }
            }
        }
        return null;
    }

    /** The raw target text of the first top-level {@code extends} line, or null. */
    private static String findTopLevelExtends(String[] lines, int baseIndent) {
        for (String l : lines) {
            if (indent(l) == baseIndent) {
                String t = maskCommentsAndStrings(l).trim();
                if (t.startsWith("extends")) {
                    return l.trim().substring("extends".length()).trim();
                }
            }
        }
        return null;
    }

    private static boolean isEnumStart(String l) {
        return maskCommentsAndStrings(l).trim().startsWith("enum");
    }

    private static int braceDelta(String l) {
        String m = maskCommentsAndStrings(l);
        int d = 0;
        for (int i = 0; i < m.length(); i++) {
            char c = m.charAt(i);
            if (c == '{') {
                d++;
            } else if (c == '}') {
                d--;
            }
        }
        return d;
    }

    private static StmtKind classify(String line) {
        // `##` doc comments are checked on the ORIGINAL line: masking would blank the line and
        // lose the FUNC_DOC section tiling (a `##` line never starts with any other keyword).
        if (line.trim().startsWith("##")) {
            return StmtKind.DOC;
        }
        String t = maskCommentsAndStrings(line).trim();
        if (t.startsWith("class_name")) {
            return StmtKind.HEADER;
        }
        if (t.startsWith("extends") || t.startsWith("@tool") || t.startsWith("@icon")) {
            return StmtKind.HEADER;
        }
        if (t.startsWith("func")) {
            return StmtKind.FUNC;
        }
        if (t.startsWith("class")) {
            return StmtKind.INNER_CLASS;
        }
        if (t.startsWith("var") || t.startsWith("const") || t.startsWith("enum")
                || t.startsWith("signal") || t.startsWith("@export") || t.startsWith("@onready")
                || t.startsWith("static") || t.startsWith("preload")) {
            return StmtKind.FIELDS;
        }
        if (t.startsWith("##")) {
            return StmtKind.DOC;
        }
        return StmtKind.MISC;
    }

    private static String parseClassName(String line) {
        String t = line.trim();
        if (t.startsWith("class")) {
            String rest = t.substring("class".length()).trim();
            if (rest.endsWith(":")) {
                rest = rest.substring(0, rest.length() - 1).trim();
            }
            int sp = rest.indexOf(' ');
            if (sp > 0) {
                rest = rest.substring(0, sp).trim();
            }
            if (!rest.isEmpty()) {
                return rest;
            }
        }
        return "Anonymous";
    }

    /** Package-visible: the chunker derives func ids and symbol metadata from it. */
    static String parseFuncName(String firstLine) {
        String t = firstLine.trim();
        if (t.startsWith("func")) {
            String rest = t.substring("func".length()).trim();
            int open = rest.indexOf('(');
            if (open > 0) {
                return rest.substring(0, open).trim();
            }
            int sp = rest.indexOf(' ');
            if (sp > 0) {
                return rest.substring(0, sp).trim();
            }
            if (!rest.isEmpty()) {
                return rest;
            }
        }
        return "unknown";
    }

    /**
     * The signature text: from {@code func name(} up to and including the line with the closing
     * {@code ):}. Package-visible: the chunker derives func ids and symbol metadata from it.
     */
    static String signatureText(String[] lines, int from, int to) {
        int depth = 0;
        int sigEnd = to;
        boolean foundOpen = false;
        for (int li = from; li < to; li++) {
            // scan the masked line so parens inside strings/comments don't end the signature early;
            // the original lines are joined below for the actual signature text.
            String m = maskCommentsAndStrings(lines[li]);
            for (int ci = 0; ci < m.length(); ci++) {
                char c = m.charAt(ci);
                if (c == '(') {
                    depth++;
                    foundOpen = true;
                } else if (c == ')') {
                    depth--;
                }
            }
            if (foundOpen && depth == 0) {
                sigEnd = li + 1;
                break;
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int li = from; li < sigEnd; li++) {
            if (li > from) {
                sb.append('\n');
            }
            sb.append(lines[li]);
        }
        return sb.toString();
    }

    /**
     * The normalized parameter text of a func span. Delegates to {@link GdscriptMemberIds#paramText}
     * (the single source of truth for id text) applied to the joined signature text.
     * Package-visible: the chunker derives func ids from it.
     */
    static String parseFuncParams(String[] lines, int from, int to) {
        return GdscriptMemberIds.paramText(signatureText(lines, from, to));
    }

    // ------------------------------------------------------------------
    // Element parsers (new: fill the model)
    // ------------------------------------------------------------------

    /** Parses a {@code var}/{@code const} declaration; null when the line is not one (e.g. an enum). */
    private static GdscriptFileModel.Field parseField(String line, int fromLine, int toLine) {
        String t = line.trim();
        while (t.startsWith("@")) {
            int sp = t.indexOf(' ');
            if (sp < 0) {
                return null;
            }
            t = t.substring(sp + 1).trim();
        }
        if (t.startsWith("static")) {
            t = t.substring("static".length()).trim();
        }
        int kw = -1;
        if (t.startsWith("var") && !isIdentChar(nextChar(t, 3))) {
            kw = 3;
        } else if (t.startsWith("const") && !isIdentChar(nextChar(t, 5))) {
            kw = 5;
        }
        if (kw < 0) {
            return null;
        }
        String rest = t.substring(kw).trim();
        int end = 0;
        while (end < rest.length() && isIdentChar(rest.charAt(end))) {
            end++;
        }
        if (end == 0) {
            return null;
        }
        String name = rest.substring(0, end);
        String after = rest.substring(end);
        int eq = after.indexOf('=');
        int cut = eq >= 0 ? eq : after.length();
        String typeText = after.substring(0, cut).trim();
        if (typeText.startsWith(":")) {
            typeText = typeText.substring(1).trim();
        }
        if (typeText.endsWith(":")) { // property-accessor header: `var x: Type:`
            typeText = typeText.substring(0, typeText.length() - 1).trim();
        }
        if (typeText.isEmpty()) {
            typeText = null;
        }
        return new GdscriptFileModel.Field(name, typeText, line, fromLine, toLine);
    }

    /** Parses a {@code signal} declaration; null when the line is not one. */
    private static GdscriptFileModel.Signal parseSignal(String line, int fromLine, int toLine) {
        String t = line.trim();
        if (t.startsWith("signal") && !isIdentChar(nextChar(t, 6))) {
            String rest = t.substring(6).trim();
            int end = 0;
            while (end < rest.length() && isIdentChar(rest.charAt(end))) {
                end++;
            }
            if (end > 0) {
                return new GdscriptFileModel.Signal(rest.substring(0, end), fromLine, toLine);
            }
        }
        return null;
    }

    /** Parses a {@code preload}/{@code load} of a static string path; null otherwise. */
    private static GdscriptFileModel.Import parseImport(String line, int fromLine) {
        String t = line.trim();
        String kind = null;
        if (t.startsWith("preload") && !isIdentChar(nextChar(t, 7))) {
            kind = "preload";
        } else if (t.startsWith("load") && !isIdentChar(nextChar(t, 4))) {
            kind = "load";
        }
        if (kind == null) {
            return null;
        }
        String rest = t.substring(kind.length()).trim();
        if (rest.startsWith("(")) {
            rest = rest.substring(1).trim();              // the standard paren form: preload("...")
        }
        if (rest.isEmpty() || (rest.charAt(0) != '"' && rest.charAt(0) != '\'')) {
            return null; // not a static path
        }
        char quote = rest.charAt(0);
        int close = rest.indexOf(quote, 1);
        if (close < 0) {
            return null;
        }
        String path = rest.substring(1, close);
        String after = rest.substring(close + 1).trim();
        if (after.startsWith(")")) {
            after = after.substring(1).trim();
        }
        String alias = null;
        if (after.startsWith("as") && !isIdentChar(nextChar(after, 2))) {
            String a = after.substring(2).trim();
            int end = 0;
            while (end < a.length() && isIdentChar(a.charAt(end))) {
                end++;
            }
            if (end > 0) {
                alias = a.substring(0, end);
            }
        }
        return new GdscriptFileModel.Import(kind, path, alias, fromLine);
    }

    private static char nextChar(String s, int idx) {
        return idx < s.length() ? s.charAt(idx) : '\0';
    }

    private static boolean isIdentChar(char c) {
        return c != '\0' && (Character.isLetterOrDigit(c) || c == '_');
    }

    // ------------------------------------------------------------------
    // Internal models (moved from GdscriptCodeChunker)
    // ------------------------------------------------------------------

    private enum StmtKind {
        HEADER, FIELDS, FUNC, INNER_CLASS, DOC, MISC
    }

    private static final class Statement {
        final StmtKind kind;
        final int from;
        final int to;

        Statement(StmtKind kind, int from, int to) {
            this.kind = kind;
            this.from = from;
            this.to = to;
        }
    }
}
