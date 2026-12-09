package de.spraener.prjxp.lptypescript;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.util.ChunkRange;
import de.spraener.prjxp.common.util.ContentSplitter;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptFileModel;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptFunction;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptMemberIds;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptMemberKind;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptStructureScanner;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptType;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptTypeKind;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Chunker für TypeScript-Dateien.
 * <p>
 * Zerlegt eine TypeScript-Datei in semantisch sinnvolle Chunks:
 * <ul>
 *   <li><b>Import-Chunk</b> — alle {@code import}-Statements der Datei</li>
 *   <li><b>Methode-Chunks</b> — Implementierungen von Klassenmethoden oder Top-Level-Funktionen
 *       (inklusive optionaler JSDoc-Kommentare als separate Chunks)</li>
 *   <li><b>Class-Frame-Chunk</b> — Klassendeklaration mit Member-Signaturen (ohne Implementierungen),
 *       Importe und optionalem JSDoc</li>
 * </ul>
 * <p>
 * Die Struktur-Erkennung (Typen, Member, Funktionen, Import-Range) liegt im geteilten
 * {@link TypeScriptStructureScanner}; dieser Chunker baut daraus die Chunk-Content-Texte.
 * <p>
 * Die Chunk-Größe und Überlappung sind über die Konfigurationsparameter
 * {@code typescript.chunksize} (Default: 1300) und {@code typescript.chunkoverlap} (Default: 100) einstellbar.
 * <p>
 * Jeder {@code classFrame}- und {@code method}-Chunk trägt das Metadatum
 * {@code graph_node} mit seiner eigenen ID (byte-identisch zu den Code-Graph-Knoten-IDs),
 * damit der Host Chunk → Knoten abbilden und {@code leiden_*} stempeln kann.
 * Import- und JSDoc-Chunks ({@code imports}/{@code methodDoc}) tragen kein {@code graph_node}.
 *
 * @author ChunkNorris Team
 * @see TypeScriptCodeSection
 */
public class TypeScriptCodeChunker implements PxChunker {

    public static final String TYPESCRIPT_CODE_MIME_TYPE = "text/x-typescript-code";

    /**
     * Metadaten-Schlüssel für die Klassifizierung von TypeScript-Code-Abschnitten.
     * <p>
     * Der zugehörige Wert ist der Name einer {@link TypeScriptCodeSection},
     * z. B. {@code "imports"}, {@code "method"} oder {@code "class_frame"}.
     */
    public static final String MDKEY_CODESECTION = "typescript_code_section";

    private final int chunkSize;
    private final int overlap;

    private static final Logger log = Logger.getLogger(TypeScriptCodeChunker.class.getName());

    /** Stateless structure scanner; one {@code scan(...)} call per file. */
    private final TypeScriptStructureScanner scanner = new TypeScriptStructureScanner();

    public TypeScriptCodeChunker() {
        this(Integer.getInteger("typescript.chunksize", 1300),
             Integer.getInteger("typescript.chunkoverlap", 100));
    }

    public TypeScriptCodeChunker(int chunkSize, int overlap) {
        this.chunkSize = chunkSize;
        this.overlap = overlap;
    }

    private static final Pattern EXPORT_PATTERN = Pattern.compile("^\\s*export\\s+.*");

    /**
     * Zerlegt eine TypeScript-Datei in semantisch strukturierte Chunks.
     * <p>
     * Der Chunking-Prozess erzeugt drei Arten von Chunks:
     * <ol>
     *   <li><b>Import-Chunk</b> — alle Import-Statements der Datei</li>
     *   <li><b>Methode-Chunks</b> — jede Klassenmethode oder Top-Level-Funktion samt Implementierung;
     *       zugehörige JSDoc-Kommentare werden als eigene Chunks extrahiert</li>
     *   <li><b>Class-Frame-Chunk</b> — Imports, optionales JSDoc und die Klassendeklaration
     *       mit Member-Signaturen (ohne Implementierungen)</li>
     * </ol>
     *
     * @param f die zu chunkende TypeScript-Datei
     * @return ein Stream von {@link PxChunk}-Objekten; leerer Stream bei Fehlern
     */
    @Override
    public Stream<PxChunk> chunk(File f) {
        try {
            List<String> codeLines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
            TypeScriptFileModel model = scanner.scan(TypeScriptMemberIds.moduleName(f), f.getName(), codeLines);

            List<PxChunk> chunks = new ArrayList<>();
            chunks.addAll(createClassFrameChunk(f, model));
            chunks.addAll(createImportChunk(f, model));
            chunks.addAll(createMethodChunks(f, model));

            return chunks.stream();
        } catch (Exception e) {
            log.warning("Exception while chunking file " + f.getAbsolutePath() + ": " + e.getMessage());
            return Stream.of();
        }
    }

    @Override
    public boolean matches(File f) {
        return f.getName().toLowerCase(Locale.ROOT).endsWith(".ts");
    }

    private Collection<PxChunk> createImportChunk(File src, TypeScriptFileModel model) {
        ChunkRange importRange = model.importRange();
        String moduleName = model.moduleName();

        return new ContentSplitter(this.chunkSize, this.overlap).splitContent(importRange, () ->
                PxChunk.create(
                        c -> c.setMimeType(TYPESCRIPT_CODE_MIME_TYPE),
                        c -> c.setParent(moduleName),
                        c -> c.setId(TypeScriptMemberIds.importsId(moduleName)),
                        c -> c.setFile(src.getAbsolutePath()),
                        c -> c.getMetadata().put(MDKEY_CODESECTION, TypeScriptCodeSection.IMPORTS.getName())
                )
        );
    }

    private void readLines(List<String> codeLines, Integer from, Integer to, Consumer<String> lineConsumer) {
        for (var line : codeLines.subList(from, to)) {
            lineConsumer.accept(line);
        }
    }

    private Collection<? extends PxChunk> createMethodChunks(File f, TypeScriptFileModel model) {
        List<PxChunk> chunks = new ArrayList<>();

        // Find classes first; enums and type aliases are graph-only kinds (Phase 03) and
        // carry no chunk
        for (var type : model.types()) {
            if (type.kind() != TypeScriptTypeKind.CLASS && type.kind() != TypeScriptTypeKind.INTERFACE) {
                continue;
            }
            createClassMethodChunks(f, model, chunks, type);
        }
        createTopLevelFunctionChunks(f, model, chunks);

        return chunks;
    }

    private void createClassMethodChunks(File f, TypeScriptFileModel model, List<PxChunk> chunks,
                                         TypeScriptType type) {
        List<String> codeLines = model.lines();

        // The original line scan jumped to `i = methodEndLine` after each emitted method and
        // the loop increment skipped one further line; members inside an already emitted
        // method body were therefore never chunked. The model lists all matching members, so
        // the same skip is reproduced here.
        int lastEmittedEndLine = type.startLine();
        for (var member : type.members()) {
            if (member.kind() == TypeScriptMemberKind.INTERFACE_SIGNATURE) {
                continue;   // interface signatures are graph-only (Phase 03) and carry no chunk
            }
            if (member.startLine() <= lastEmittedEndLine) {
                continue;   // inside a previously emitted method body
            }
            lastEmittedEndLine = member.endLine();

            String prefix = "\t// Method %s in class %s:\n".formatted(member.name(), type.name());
            String id = member.id();
            boolean hasDoc = false;

            // Check for JSDoc comment above method
            if (member.docStartLine() >= 0) {
                StringBuilder jsdocContent = new StringBuilder();
                jsdocContent.append(prefix);
                hasDoc = true;
                for (int j = member.docStartLine(); j < member.startLine(); j++) {
                    jsdocContent.append(codeLines.get(j)).append('\n');
                }
                chunks.addAll(new ContentSplitter(this.chunkSize, this.overlap)
                        .splitContent(jsdocContent, member.docStartLine(), member.startLine(), () ->
                                PxChunk.create(
                                        c -> c.setMimeType(TYPESCRIPT_CODE_MIME_TYPE),
                                        c -> c.setParent(id),
                                        c -> c.setId(TypeScriptMemberIds.docId(id)),
                                        c -> c.setFile(f.getAbsolutePath()),
                                        c -> c.getMetadata().put(MDKEY_CODESECTION, TypeScriptCodeSection.METHOD_DOC.getName())
                                )
                        ));
            }

            // Method implementation
            StringBuilder methodImpl = new StringBuilder();
            readLines(codeLines, member.startLine(), member.endLine(), l -> methodImpl.append(l).append('\n'));
            if (!hasDoc) {
                methodImpl.insert(0, prefix);
            }
            chunks.addAll(new ContentSplitter(this.chunkSize, this.overlap)
                    .splitContent(
                            methodImpl.toString(),
                            member.startLine(),
                            member.endLine(),
                            () -> PxChunk.create(
                                    c -> c.setMimeType(TYPESCRIPT_CODE_MIME_TYPE),
                                    c -> c.setParent(type.id()),
                                    c -> c.setId(id),
                                    c -> c.setFile(f.getAbsolutePath()),
                                    c -> c.getMetadata().put(MDKEY_CODESECTION, TypeScriptCodeSection.METHOD.getName()),
                                    c -> c.getMetadata().put(GraphMetadata.GRAPH_NODE, id)
                            )
                    ));
        }
    }

    private void createTopLevelFunctionChunks(File f, TypeScriptFileModel model, List<PxChunk> chunks) {
        List<String> codeLines = model.lines();
        String moduleName = model.moduleName();

        // The original line scan jumped to `i = functionEndLine` after each emitted function
        // and the loop increment skipped one further line; functions inside an already
        // emitted function body were therefore never chunked. The model lists all matching
        // functions, so the same skip is reproduced here.
        int lastEmittedEndLine = -1;
        for (var function : model.functions()) {
            if (function.startLine() <= lastEmittedEndLine) {
                continue;   // inside a previously emitted function body
            }
            lastEmittedEndLine = function.endLine();

            String id = function.id();

            // Check for JSDoc comment
            if (function.docStartLine() >= 0) {
                StringBuilder jsdocContent = new StringBuilder();
                for (int j = function.docStartLine(); j < function.startLine(); j++) {
                    jsdocContent.append(codeLines.get(j)).append('\n');
                }
                chunks.addAll(new ContentSplitter(this.chunkSize, this.overlap)
                        .splitContent(jsdocContent, function.docStartLine(), function.startLine(), () ->
                                PxChunk.create(
                                        c -> c.setMimeType(TYPESCRIPT_CODE_MIME_TYPE),
                                        c -> c.setParent(id),
                                        c -> c.setId(TypeScriptMemberIds.docId(id)),
                                        c -> c.setFile(f.getAbsolutePath()),
                                        c -> c.getMetadata().put(MDKEY_CODESECTION, TypeScriptCodeSection.METHOD_DOC.getName())
                                )
                        ));
            }

            // Function implementation
            StringBuilder functionImpl = new StringBuilder();
            readLines(codeLines, function.startLine(), function.endLine(), l -> functionImpl.append(l).append('\n'));
            chunks.addAll(new ContentSplitter(this.chunkSize, this.overlap)
                    .splitContent(
                            functionImpl.toString(),
                            function.startLine(),
                            function.endLine(),
                            () -> PxChunk.create(
                                    c -> c.setMimeType(TYPESCRIPT_CODE_MIME_TYPE),
                                    c -> c.setParent(moduleName),
                                    c -> c.setId(id),
                                    c -> c.setFile(f.getAbsolutePath()),
                                    c -> c.getMetadata().put(MDKEY_CODESECTION, TypeScriptCodeSection.METHOD.getName()),
                                    c -> c.getMetadata().put(GraphMetadata.GRAPH_NODE, id)
                            )
                    ));
        }
    }

    private Collection<? extends PxChunk> createClassFrameChunk(File f, TypeScriptFileModel model) {
        List<PxChunk> chunks = new ArrayList<>();
        List<String> codeLines = model.lines();

        for (var type : model.types()) {
            if (type.kind() != TypeScriptTypeKind.CLASS && type.kind() != TypeScriptTypeKind.INTERFACE) {
                continue;   // enums and type aliases are graph-only kinds (Phase 03)
            }
            StringBuilder content = new StringBuilder();

            // Add imports
            content.append(model.importRange().toCode());
            if (type.startLine() >= 0) {
                content.append(codeLines.get(type.startLine())).append("\n");
            }
            // Find and add JSDoc comment if exists
            if (type.startLine() > 0 && codeLines.get(type.startLine() - 1).trim().startsWith("*")) {
                int jsdocStart = scanner.findJsDocStart(codeLines, type.startLine() - 1);
                if (jsdocStart >= 0) {
                    for (int i = jsdocStart; i < type.startLine(); i++) {
                        content.append(codeLines.get(i)).append('\n');
                    }
                }
            }

            // Add class declaration
            int classEndLine = type.endLine();

            // Add class members (properties and method signatures)
            addClassMembers(codeLines, type.startLine(), classEndLine, content);

            content.append("}\n");

            int fromLine = type.startLine();
            String frameId = type.id();

            chunks.addAll(
                    new ContentSplitter(this.chunkSize, this.overlap).splitContent(content.toString(), fromLine, classEndLine,
                            () -> PxChunk.create(
                                    c -> c.setMimeType(TYPESCRIPT_CODE_MIME_TYPE),
                                    c -> c.setId(frameId),
                                    c -> c.setFile(f.getAbsolutePath()),
                                    c -> c.getMetadata().put(MDKEY_CODESECTION, TypeScriptCodeSection.CLASS_FRAME.getName()),
                                    c -> c.getMetadata().put(GraphMetadata.GRAPH_NODE, frameId)
                            )
                    )
            );
        }

        return chunks;
    }

    private void addClassMembers(List<String> codeLines, int classStartLine, int classEndLine, StringBuilder content) {
        content.append("\n");

        for (int i = classStartLine + 1; i < classEndLine && i < codeLines.size(); i++) {
            String line = codeLines.get(i);

            // Add property declarations
            if (!line.trim().startsWith("//") && !line.trim().startsWith("*") &&
                    !scanner.isMethodLine(line) &&
                    (line.contains(":") || line.contains("=")) &&
                    !line.contains("{")) {
                content.append("    ").append(line).append('\n');
            }

            // Add method signatures
            if (scanner.isMethodLine(line)) {
                if (scanner.isControlFlowKeyword(scanner.extractMethodName(line))) {
                    continue;   // control flow is not a class member
                }
                if (line.endsWith("{")) {
                    line = line.replace("{", "").trim();
                    line = line + ";";
                }
                content.append("    ").append(line);
                content.append('\n');
                i = findMethodEnd(codeLines, i, classEndLine);
            }
        }
    }

    private int findMethodEnd(List<String> codeLines, int startLine, int classEndLine) {
        int braceCount = 0;
        boolean foundOpening = false;

        for (int i = startLine; i < classEndLine; i++) {
            String line = codeLines.get(i);
            for (char c : line.toCharArray()) {
                if (c == '{') {
                    braceCount++;
                    foundOpening = true;
                } else if (c == '}') {
                    braceCount--;
                }
            }
            if (foundOpening && braceCount == 0) {
                return i + 1;
            }
        }
        return classEndLine;
    }
}
