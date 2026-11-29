package de.spraener.prjxp.chuno.code.java;

import com.github.javaparser.ParseProblemException;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumConstantDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import de.spraener.prjxp.chuno.code.CodeGraphCoordinator;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.code.java.JavaCodeSection;
import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.GraphNode;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.SymbolMetadata;
import de.spraener.prjxp.common.model.PxFileType;
import de.spraener.prjxp.common.util.ChunkRange;
import de.spraener.prjxp.common.util.ContentSplitter;
import de.spraener.prjxp.common.util.ValueContainer;
import lombok.extern.java.Log;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Component
@Log
public class JavaCodeChunker implements PxChunker {
    private static final String CHUNKER_NAME = "JavaCodeChunker";
    public static final String JAVA_CODE_MIME_TYPE = "text/x-java-code";
    public static final String MDKEY_CODESECTION = "java_code_section";
    /**
     * Upper bound for how far the verbatim frame prefix may extend to cover field declarations.
     * Keeps the frame small when fields are spread across the file; beyond the bound those field
     * lines stay synthetic (and therefore unanchorable) instead of bloating the embedding.
     */
    private static final int MAX_FRAME_FIELD_SPAN_LINES = 60;
    /** Locates a type declaration by keyword and name (skips annotations that contain '{'). */
    private static final Pattern TYPE_DECLARATION =
            Pattern.compile("\\b(class|interface|enum|record|@interface)\\s+([A-Za-z_$][\\w$]*)");

    private final JavaDependencyHandler javaDependencyHandler;
    private final CodeGraphCoordinator codeGraphCoordinator;
    private final JavaFQNamesMapper fqNamesMapper;
    private final JavaParserFactory javaParserFactory;

    /**
     * {@code codeGraphCoordinator} is injected lazily to break the bean cycle
     * {@code LanguagePackRegistry → JavaChunkerPack → JavaCodeChunker → CodeGraphCoordinator →
     * LanguagePackRegistry}: the coordinator depends on the registry, which depends on the Java
     * pack, which depends on this chunker. The proxy is resolved on first use, after the registry
     * is fully constructed.
     */
    public JavaCodeChunker(JavaDependencyHandler javaDependencyHandler,
                           @Lazy CodeGraphCoordinator codeGraphCoordinator,
                           JavaFQNamesMapper fqNamesMapper,
                           JavaParserFactory javaParserFactory) {
        this.javaDependencyHandler = javaDependencyHandler;
        this.codeGraphCoordinator = codeGraphCoordinator;
        this.fqNamesMapper = fqNamesMapper;
        this.javaParserFactory = javaParserFactory;
    }

    @Value("${prjxp.java.chunksize:1000}")
    private int chunkSize;
    @Value("${prjxp.java.chunkoverlap:100}")
    private int overlap;

    @Override
    public Stream<PxChunk> chunk(File f) {
        try {
            List<String> codeLines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
            CompilationUnit cu = javaParserFactory.parse(f);

            // package-info.java / module-info.java declare no type. They still carry the package's
            // documentation, so they get a single whole-file chunk instead of being dropped.
            if (cu.getPrimaryType().isEmpty()) {
                return createFileOnlyChunks(f, cu, codeLines).stream();
            }

            javaDependencyHandler.fillDependencies(cu);

            Map<String, GraphNode> graphNodes = graphNodes();

            List<PxChunk> chunks = new ArrayList<>();
            chunks.addAll(createImportChunk(f, cu, codeLines, graphNodes));
            chunks.addAll(createMethodChunks(f, cu, codeLines, graphNodes));
            chunks.addAll(createEnumConstantChunks(f, cu, codeLines));
            chunks.addAll(createClassFrameChunk(f, cu, codeLines, graphNodes));
            chunks.addAll(createMetaChunk(cu, chunks, codeLines));
            return chunks.stream();
        } catch( ParseProblemException ppXC ) {
            for( var problem : ppXC.getProblems() ) {
                log.warning("Parse-Problem while chunking file " + f.getAbsolutePath() + ": " + problem.getMessage());
            }
            try {
                return rawFallback(f, Files.readAllLines(f.toPath(), StandardCharsets.UTF_8));
            } catch (Exception readError) {
                log.warning("Raw fallback failed for " + f.getAbsolutePath() + ": " + readError.getMessage());
                return Stream.of();
            }
        } catch (Exception e) {
            log.warning("Exception while chunking file " + f.getAbsolutePath() + ": " + e.getMessage());
            try {
                return rawFallback(f, Files.readAllLines(f.toPath(), StandardCharsets.UTF_8));
            } catch (Exception readError) {
                log.warning("Raw fallback failed for " + f.getAbsolutePath() + ": " + readError.getMessage());
                return Stream.of();
            }
        }
    }

    /**
     * Ganze Datei als Zeilen-Units ohne Semantik — Fallback, wenn der Parse fehlschlägt.
     * Die Parts sind zeilengleich geschnitten (~10k Zeichen, Brüche nur auf Zeilengrenzen),
     * damit die '\n'-getrennte Concatenation im Provider-Fallback (frames.isEmpty()) den
     * Dateitext exakt rekonstruiert — auch bei mehreren Parts.
     */
    private Stream<PxChunk> rawFallback(File f, List<String> codeLines) {
        String content = String.join("\n", codeLines);
        if (content.isBlank()) { return Stream.of(); }
        List<PxChunk> parts = new ArrayList<>();
        StringBuilder part = new StringBuilder();
        int partStartLine = 1;
        int lineNo = 0;
        for (String line : codeLines) {
            if (part.length() > 0 && part.length() + 1 + line.length() > 10_000) {
                parts.add(createRawPart(f, part.toString(), partStartLine, lineNo));
                part.setLength(0);
                partStartLine = lineNo + 1;
            }
            if (part.length() > 0) {
                part.append('\n');
            }
            part.append(line);
            lineNo++;
        }
        if (part.length() > 0) {
            parts.add(createRawPart(f, part.toString(), partStartLine, lineNo));
        }
        for (int i = 0; i < parts.size(); i++) {
            parts.get(i).setPart(i);
            parts.get(i).setTotal(parts.size());
        }
        return parts.stream();
    }

    private PxChunk createRawPart(File f, String content, int fromLine, int toLineInclusive) {
        return PxChunk.create(
                c -> c.setMimeType(JAVA_CODE_MIME_TYPE),
                c -> c.setId(f.getAbsolutePath()),
                c -> c.setFile(f.getAbsolutePath()),
                c -> c.setContent(content),
                c -> c.setFromLine("" + fromLine),
                c -> c.setToLine("" + (toLineInclusive + 1)),
                c -> c.getMetadata().put(MDKEY_CODESECTION, JavaCodeSection.RAW_FILE.getName()));
    }

    /**
     * Whole-file chunk for compilation units without a type declaration. {@code package-info.java}
     * is labelled {@link JavaCodeSection#PACKAGE_INFO} (and gets the package as parent/prefix so it
     * is retrievable as the package's documentation); any other type-less file
     * (e.g. {@code module-info.java}) stays a plain {@link JavaCodeSection#RAW_FILE} chunk.
     */
    private Collection<PxChunk> createFileOnlyChunks(File f, CompilationUnit cu, List<String> codeLines) {
        String content = String.join("\n", codeLines);
        if (content.isBlank()) {
            return List.of();
        }
        String pkgName = cu.getPackageDeclaration().map(pd -> pd.getName().asString()).orElse("");
        boolean packageInfo = "package-info.java".equals(f.getName());
        String id = packageInfo
                ? (pkgName.isBlank() ? "package-info" : pkgName + ".package-info")
                : f.getAbsolutePath();
        JavaCodeSection section = packageInfo ? JavaCodeSection.PACKAGE_INFO : JavaCodeSection.RAW_FILE;
        return new ContentSplitter(this.chunkSize, this.overlap)
                .splitContent(content, 0, codeLines.size(), () ->
                        PxChunk.create(
                                c -> c.setMimeType(JAVA_CODE_MIME_TYPE),
                                c -> c.setId(id),
                                c -> c.setFile(f.getAbsolutePath()),
                                c -> c.setParent(pkgName.isBlank() ? null : pkgName),
                                c -> c.setEmbeddingPrefix(pkgName.isBlank() ? null : pkgName),
                                c -> c.getMetadata().put(MDKEY_CODESECTION, section.getName())
                        ));
    }

    @Override
    public boolean matches(File f) {
        return PxFileType.JAVA_CODE.matches(f);
    }

    /** The weighted graph's nodes by id (empty map when no graph was built this run). */
    private Map<String, GraphNode> graphNodes() {
        return codeGraphCoordinator.weightedGraph().map(CodeGraph::nodeById).orElse(Map.of());
    }

    /**
     * Stamps the graph-node id plus the Leiden cluster/weight onto a chunk.
     * <p>
     * Only nodes that are part of the current run's weighted graph are stamped. The live-update
     * path ({@code ChunkProcess.executeForFiles}) does not publish the pre-walk event, so no graph
     * is built there; stamping a bare {@code graph_node} would leave the chunk without
     * {@code leiden_cluster_id}/{@code leiden_weight} and break the metadata contract that every
     * graph node carries its Leiden rating.
     */
    private void applyGraphMetadata(PxChunk c, String graphNode, Map<String, GraphNode> graphNodes) {
        if (graphNode == null || graphNode.isBlank()) return;
        GraphNode node = graphNodes.get(graphNode);
        if (node == null) return;
        c.getMetadata().put(GraphMetadata.GRAPH_NODE, graphNode);
        if (node.clusterId() != null) c.getMetadata().put(GraphMetadata.LEIDEN_CLUSTER_ID, node.clusterId());
        c.getMetadata().put(GraphMetadata.LEIDEN_WEIGHT, String.valueOf(node.weight()));
    }

    private ChunkRange getImportsRange(CompilationUnit cu, List<String> codeLines) {
        final ValueContainer<Integer> vcFromLine = new ValueContainer(Integer.MAX_VALUE);
        final ValueContainer<Integer> vcToLine = new ValueContainer(0);
        for (var imp : cu.getImports()) {
            imp.getRange().ifPresent(r -> {
                        if (r.begin.line < vcFromLine.getValue()) {
                            vcFromLine.setValue(r.begin.line);
                        }
                        if (r.end.line > vcToLine.getValue()) {
                            vcToLine.setValue(r.end.line);
                        }
                    }
            );
        }
        if (vcFromLine.getValue() == Integer.MAX_VALUE) {
            return ChunkRange.EMPTY;
        }
        int fromLine = vcFromLine.getValue() - 1;
        int toLine = vcToLine.getValue();
        return new ChunkRange(fromLine, toLine, codeLines);
    }

    private Collection<PxChunk> createImportChunk(File src, CompilationUnit cu, List<String> codeLines, Map<String, GraphNode> graphNodes) throws IOException {
        ChunkRange importRange = getImportsRange(cu, codeLines);
        String primaryTypeFqn = cu.getPrimaryType()
                .flatMap(TypeDeclaration::getFullyQualifiedName)
                .orElseGet(() -> cu.getPrimaryType().map(TypeDeclaration::getNameAsString).orElse(""));
        String primaryTypeName = cu.getPrimaryType().map(TypeDeclaration::getNameAsString).orElse("");
        return new ContentSplitter(this.chunkSize, this.overlap).splitContent(importRange, () ->
                PxChunk.create(
                        c -> c.setMimeType(JAVA_CODE_MIME_TYPE),
                        c -> c.setParent(primaryTypeFqn),
                        c -> c.setId(primaryTypeFqn + ".imports"),
                        c -> c.setFile(src.getAbsolutePath()),
                        c -> c.getMetadata().put(MDKEY_CODESECTION, JavaCodeSection.IMPORTS.getName()),
                        c -> SymbolMetadata.applyClass(c.getMetadata(), JavaCodeSection.IMPORTS.getName(),
                                primaryTypeFqn,
                                primaryTypeName),
                        c -> applyGraphMetadata(c, primaryTypeFqn, graphNodes)
                )
        );
    }

    private void readLines(List<String> codeLines, Integer from, Integer to, Consumer<String> lineConsumer) {
        for (var line : codeLines.subList(from, to)) {
            lineConsumer.accept(line);
        }
    }

    /** Alle Typen der Datei: Top-Level + rekursiv verschachtelt (BFS, Reihenfolge = Quelltext). */
    private List<TypeDeclaration<?>> collectTypes(CompilationUnit cu) {
        List<TypeDeclaration<?>> result = new ArrayList<>(cu.getTypes());
        Deque<TypeDeclaration<?>> queue = new ArrayDeque<>(result);
        while (!queue.isEmpty()) {
            TypeDeclaration<?> t = queue.poll();
            for (Node member : t.getMembers()) {
                if (member instanceof TypeDeclaration<?> nested) { result.add(nested); queue.add(nested); }
            }
        }
        return result;
    }

    private Collection<? extends PxChunk> createMethodChunks(File f, CompilationUnit cu, List<String> codeLines, Map<String, GraphNode> graphNodes) {
        List<PxChunk> chunks = new ArrayList<>();
        var primaryType = cu.getPrimaryType();
        primaryType.ifPresent(pt -> createContainedMethodChunks(f, cu, chunks, pt, codeLines, graphNodes));
        for (var subClazz : collectTypes(cu)) {
            if (primaryType.isEmpty() || !subClazz.equals(primaryType.get())) {
                createContainedMethodChunks(f, cu, chunks, subClazz, codeLines, graphNodes);
            }
        }
        return chunks;
    }

    private void createContainedMethodChunks(File f, CompilationUnit cu, List<PxChunk> chunks, TypeDeclaration<?> type, List<String> codeLines, Map<String, GraphNode> graphNodes) {
        String clazzName = type.getFullyQualifiedName().orElse(type.getNameAsString());
        String pkgName = cu.getPackageDeclaration().map(pd -> pd.getName().toString()).orElse("");
        String typeFqn = type.getFullyQualifiedName().orElse(type.getNameAsString());
        List<String> imports = cu.getImports().stream().map(i -> i.getNameAsString()).toList();

        for (var m : type.getMethods()) {
            String methodSig = m.getDeclarationAsString(false, false, false);
            String id = clazzName + "." + methodSig;
            List<String> paramFqns = m.getParameters().stream()
                    .map(p -> JavaGraphIds.resolveTypeName(p.getType(), fqNamesMapper, pkgName, imports))
                    .toList();
            String graphNode = JavaGraphIds.methodId(typeFqn, m.getNameAsString(), paramFqns);
            m.getJavadocComment().ifPresent(jc -> {
                StringBuilder content = new StringBuilder();
                int fromLine = jc.getRange().get().begin.line - 1;
                int toLine = jc.getRange().get().end.line;
                readLines(codeLines, fromLine, toLine, l -> content.append(l).append('\n'));
                chunks.addAll(new ContentSplitter(this.chunkSize, this.overlap)
                        .splitContent(content, fromLine, toLine, () ->
                                PxChunk.create(
                                        c -> c.setMimeType(JAVA_CODE_MIME_TYPE),
                                        c -> c.setParent(id),
                                        c -> c.setId(id + ".javadoc"),
                                        c -> c.setFile(f.getAbsolutePath()),
                                        c -> c.getMetadata().put(MDKEY_CODESECTION, JavaCodeSection.METHOD_DOC.getName()),
                                        c->c.setEmbeddingPrefix(pkgName+" "+type.getName().asString()),
                                        c -> SymbolMetadata.applyMethod(c.getMetadata(), JavaCodeSection.METHOD_DOC.getName(),
                                                clazzName, m.getNameAsString(), methodSig),
                                        c -> applyGraphMetadata(c, graphNode, graphNodes)
                            )
                ));
            });
            // The range already spans the annotations, so readLines captures them from the
            // source (with correct indentation) — no separate annotation block is added.
            StringBuilder methodImpl = new StringBuilder();
            int fromLine = m.getRange().get().begin.line - 1;
            int toLine = m.getRange().get().end.line;
            readLines(codeLines, fromLine, toLine, l -> methodImpl.append(l).append('\n'));
            chunks.addAll(new ContentSplitter(this.chunkSize, this.overlap)
                    .splitContent(
                            methodImpl.toString(),
                            fromLine,
                            toLine,
                            () -> PxChunk.create(
                                    c -> c.setMimeType(JAVA_CODE_MIME_TYPE),
                                    c -> c.setParent(type.getFullyQualifiedName().orElse(type.getNameAsString())),
                                    c -> c.setId(id),
                                    c -> c.setFile(f.getAbsolutePath()),
                                    c -> c.setEmbeddingPrefix(pkgName+" "+type.getName().asString()),
                                    c -> c.getMetadata().put(MDKEY_CODESECTION, JavaCodeSection.METHOD.getName()),
                                    c -> SymbolMetadata.applyMethod(c.getMetadata(), JavaCodeSection.METHOD.getName(),
                                            clazzName, m.getNameAsString(), methodSig),
                                    c -> applyGraphMetadata(c, graphNode, graphNodes)
                        )
                ));
        }

        // Constructor chunks — same structure as methods but with CONSTRUCTOR section
        for (var ctor : type.getConstructors()) {
            String ctorSig = ctor.getDeclarationAsString(false, false, false);
            String id = clazzName + "." + ctorSig;
            List<String> paramFqns = ctor.getParameters().stream()
                    .map(p -> JavaGraphIds.resolveTypeName(p.getType(), fqNamesMapper, pkgName, imports))
                    .toList();
            String graphNode = JavaGraphIds.methodId(typeFqn, ctor.getNameAsString(), paramFqns);
            ctor.getJavadocComment().ifPresent(jc -> {
                StringBuilder content = new StringBuilder();
                int fromLine = jc.getRange().get().begin.line - 1;
                int toLine = jc.getRange().get().end.line;
                readLines(codeLines, fromLine, toLine, l -> content.append(l).append('\n'));
                chunks.addAll(new ContentSplitter(this.chunkSize, this.overlap)
                        .splitContent(content, fromLine, toLine, () ->
                                PxChunk.create(
                                        c -> c.setMimeType(JAVA_CODE_MIME_TYPE),
                                        c -> c.setParent(id),
                                        c -> c.setId(id + ".javadoc"),
                                        c -> c.setFile(f.getAbsolutePath()),
                                        c -> c.getMetadata().put(MDKEY_CODESECTION, JavaCodeSection.METHOD_DOC.getName()),
                                        c->c.setEmbeddingPrefix(pkgName+" "+type.getName().asString()),
                                        c -> SymbolMetadata.applyMethod(c.getMetadata(), JavaCodeSection.METHOD_DOC.getName(),
                                                clazzName, ctor.getNameAsString(), ctorSig),
                                        c -> applyGraphMetadata(c, graphNode, graphNodes)
                                )
                        ));
            });
            // The range already spans the annotations, so readLines captures them from the
            // source (with correct indentation) — no separate annotation block is added.
            StringBuilder ctorImpl = new StringBuilder();
            int fromLine = ctor.getRange().get().begin.line - 1;
            int toLine = ctor.getRange().get().end.line;
            readLines(codeLines, fromLine, toLine, l -> ctorImpl.append(l).append('\n'));
            chunks.addAll(new ContentSplitter(this.chunkSize, this.overlap)
                    .splitContent(
                            ctorImpl.toString(),
                            fromLine,
                            toLine,
                            () -> PxChunk.create(
                                    c -> c.setMimeType(JAVA_CODE_MIME_TYPE),
                                    c -> c.setParent(type.getFullyQualifiedName().orElse(type.getNameAsString())),
                                    c -> c.setId(id),
                                    c -> c.setFile(f.getAbsolutePath()),
                                    c -> c.setEmbeddingPrefix(pkgName+" "+type.getName().asString()),
                                    c -> c.getMetadata().put(MDKEY_CODESECTION, JavaCodeSection.CONSTRUCTOR.getName()),
                                    c -> SymbolMetadata.applyMethod(c.getMetadata(), JavaCodeSection.CONSTRUCTOR.getName(),
                                            clazzName, ctor.getNameAsString(), ctorSig),
                                    c -> applyGraphMetadata(c, graphNode, graphNodes)
                            )
                    ));
        }
    }

    private Collection<? extends PxChunk> createEnumConstantChunks(File f, CompilationUnit cu, List<String> codeLines) {
        List<PxChunk> chunks = new ArrayList<>();
        String pkgName = cu.getPackageDeclaration().map(pd -> pd.getName().toString()).orElse("");

        for (TypeDeclaration<?> t : collectTypes(cu)) {
            if (!(t instanceof EnumDeclaration)) {
                continue;
            }
            EnumDeclaration e = (EnumDeclaration) t;
            if (e.getEntries().isEmpty()) {
                continue;
            }

            String fqn = t.getFullyQualifiedName().orElse(t.getNameAsString());
            int fromLine = e.getEntries().get(0).getRange().get().begin.line - 1; // 0-based
            int toLine = e.getEntries().get(e.getEntries().size() - 1).getRange().get().end.line; // 1-based

            // Only extend toLine if the last constant's line does not already contain the
            // ';' separator — otherwise we would swallow the following field/method lines.
            if (!codeLines.get(toLine - 1).contains(";")) {
                for (int i = 0; i < 5 && toLine + i < codeLines.size(); i++) {
                    if (codeLines.get(toLine + i).contains(";")) {
                        toLine = toLine + i + 1; // make it exclusive upper bound for readLines
                        break;
                    }
                }
            }

            StringBuilder content = new StringBuilder();
            readLines(codeLines, fromLine, toLine, l -> content.append(l).append('\n'));

            chunks.addAll(new ContentSplitter(this.chunkSize, this.overlap)
                    .splitContent(
                            content.toString(),
                            fromLine,
                            toLine,
                            () -> PxChunk.create(
                                    c -> c.setMimeType(JAVA_CODE_MIME_TYPE),
                                    c -> c.setParent(fqn),
                                    c -> c.setId(fqn + ".constants"),
                                    c -> c.setFile(f.getAbsolutePath()),
                                    c -> c.setEmbeddingPrefix(pkgName + " " + t.getName().asString()),
                                    c -> c.getMetadata().put(MDKEY_CODESECTION, JavaCodeSection.ENUM_CONSTANTS.getName()),
                                    c -> SymbolMetadata.applyClass(c.getMetadata(), JavaCodeSection.ENUM_CONSTANTS.getName(),
                                            fqn, t.getName().asString())
                            )
                    ));
        }
        return chunks;
    }

    private Collection<? extends PxChunk> createClassFrameChunk(File f, CompilationUnit cu, List<String> codeLines, Map<String, GraphNode> graphNodes) {
        List<PxChunk> chunks = new ArrayList<>();
        for (var clazz : collectTypes(cu)) {
            int declIdx = clazz.getRange().get().begin.line - 1;
            int headerEndIdx = classHeaderEndIndex(clazz, codeLines);
            int prefixEndIdx = Math.min(
                    Math.max(headerEndIdx, lastFieldEndIndex(clazz, headerEndIdx)),
                    headerEndIdx + MAX_FRAME_FIELD_SPAN_LINES);
            // The frame starts with a verbatim source prefix: for a top-level type from the first
            // file line (so package/imports survive), for a nested type from its own declaration
            // (to avoid duplicating the outer type). The prefix extends through the field block so
            // fields stay line-addressable; only the signature block below is synthetic.
            boolean topLevel = clazz.getParentNode().map(p -> p instanceof CompilationUnit).orElse(false);
            int prefixStartIdx = topLevel ? 0 : declIdx;
            StringBuilder content = new StringBuilder();
            for (int idx = prefixStartIdx; idx <= prefixEndIdx && idx < codeLines.size(); idx++) {
                content.append(codeLines.get(idx)).append('\n');
            }
            int verbatimFirstLine = prefixStartIdx + 1;
            int verbatimLastLine = Math.min(prefixEndIdx, codeLines.size() - 1) + 1;

            content.append("\n");
            for (var ctor : clazz.getConstructors()) {
                addAnnotationsIfExist(content, ctor, "    ");
                content.append("    ").append(ctor.getDeclarationAsString(false, false, false)).append('\n');
            }
            for (var m : clazz.getMethods()) {
                addAnnotationsIfExist(content, m, "    ");
                content.append("    ").append(m.getDeclarationAsString(false, false, false)).append('\n');
            }
            content.append("}\n");
            int fromLine = prefixStartIdx;   // 0-based index of the first content line
            int toLine = clazz.getRange().get().end.line;
            chunks.addAll(
                    new ContentSplitter(this.chunkSize, this.overlap).splitContent(content.toString(), fromLine, toLine,
                            () -> {
                                return PxChunk.create(
                                        c -> c.setMimeType(JAVA_CODE_MIME_TYPE),
                                        c -> c.setId(clazz.getFullyQualifiedName().orElse(clazz.getNameAsString())),
                                        c -> c.setFile(f.getAbsolutePath()),
                                c -> c.getMetadata().put(MDKEY_CODESECTION, JavaCodeSection.CLAZZ_FRAME.getName()),
                                c -> c.getMetadata().put(PxChunk.PXCHUNK_VERBATIM_LINES,
                                        verbatimFirstLine + "-" + verbatimLastLine),
                                c -> SymbolMetadata.applyClass(c.getMetadata(), JavaCodeSection.CLAZZ_FRAME.getName(),
                                        clazz.getFullyQualifiedName().orElse(clazz.getNameAsString()),
                                        clazz.getNameAsString()),
                                        c -> applyGraphMetadata(c, clazz.getFullyQualifiedName().orElse(clazz.getNameAsString()), graphNodes)
                    );
                            }

                    )
            );
        }
        return chunks;
    }

    /**
     * Index (0-based) of the last source line belonging to the type declaration header: the line
     * that opens the type body. The declaration is located by its keyword and name, because the
     * parser range may start at the annotations — and an annotation argument such as
     * {@code @Profile({A, B})} contains a '{' that must not be mistaken for the type body.
     */
    private static int classHeaderEndIndex(TypeDeclaration<?> clazz, List<String> codeLines) {
        int start = Math.max(0, clazz.getRange().map(r -> r.begin.line - 1).orElse(0));
        if (start >= codeLines.size()) {
            return Math.max(0, codeLines.size() - 1);
        }
        String name = clazz.getNameAsString();
        int declarationIdx = -1;
        for (int idx = start; idx < codeLines.size(); idx++) {
            Matcher matcher = TYPE_DECLARATION.matcher(codeLines.get(idx));
            if (matcher.find() && name.equals(matcher.group(2))) {
                declarationIdx = idx;
                break;
            }
        }
        if (declarationIdx < 0) {
            return Math.min(start, codeLines.size() - 1);
        }
        if (codeLines.get(declarationIdx).contains("{")) {
            return declarationIdx;
        }
        for (int idx = declarationIdx + 1; idx < codeLines.size(); idx++) {
            if (codeLines.get(idx).contains("{")) {
                return idx;
            }
        }
        return declarationIdx;
    }

    /** Index (0-based) of the end of the last field declaration, or {@code fallback} without fields. */
    private static int lastFieldEndIndex(TypeDeclaration<?> clazz, int fallback) {
        int last = fallback;
        for (var field : clazz.getFields()) {
            last = Math.max(last, field.getRange().map(r -> r.end.line - 1).orElse(last));
        }
        return last;
    }

    private void addAnnotationsIfExist(StringBuilder content, MethodDeclaration m, String identation) {
        String annotations = m.getAnnotations().stream()
                .map(AnnotationExpr::toString)
                .collect(Collectors.joining("\n" + identation));
        if (StringUtils.hasText(annotations)) {
            content.append(identation).append(annotations).append('\n');
        }
    }

    private void addAnnotationsIfExist(StringBuilder content, ConstructorDeclaration ctor, String identation) {
        String annotations = ctor.getAnnotations().stream()
                .map(AnnotationExpr::toString)
                .collect(Collectors.joining("\n" + identation));
        if (StringUtils.hasText(annotations)) {
            content.append(identation).append(annotations).append('\n');
        }
    }

    private Collection<? extends PxChunk> createMetaChunk(CompilationUnit cu, List<PxChunk> chunks, List<String> codeLines) {
        return List.of();
    }

}
