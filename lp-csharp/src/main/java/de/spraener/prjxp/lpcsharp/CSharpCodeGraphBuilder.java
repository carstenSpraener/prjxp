package de.spraener.prjxp.lpcsharp;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import de.spraener.prjxp.common.model.PxFileType;
import de.spraener.prjxp.lpcsharp.grammar.CSharpLexer;
import de.spraener.prjxp.lpcsharp.grammar.CSharpParser;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Builds the C# code knowledge graph from the Roslyn-derived parse tree.
 *
 * <p>Node ids are identical to the chunker's ids ({@code Namespace.Type} for types,
 * {@code Namespace.Type.Method(int a, int b)} for methods/constructors), so the host can
 * stamp {@code graph_node} on the matching chunks. The host drives the lifecycle
 * ({@link #beginRun(Path)} / {@link #process(File)} / {@link #build()}) and owns the
 * weighting; this builder returns a raw, unrated graph.
 *
 * <p>Resolution is precision-first: a name is only turned into an edge when it resolves
 * unambiguously against the project-wide symbol index (namespace, usings, aliases, then a
 * unique simple name). Unknown, external or ambiguous names produce no edge. Usings never
 * produce {@code IMPORT} edges.
 *
 * <p>Not thread-safe: one run at a time.
 */
public class CSharpCodeGraphBuilder implements CodeGraphBuilder {

    public static final String LANGUAGE = "csharp";

    private static final Logger log = Logger.getLogger(CSharpCodeGraphBuilder.class.getName());

    /** C# predefined value/reference types that never resolve to a project node. */
    private static final Set<String> PREDEFINED = Set.of(
            "bool", "byte", "char", "decimal", "double", "float", "int", "long",
            "object", "sbyte", "short", "string", "uint", "ulong", "ushort", "void",
            "dynamic", "nint", "nuint");

    private static final List<String> TYPE_PREFIXES = List.of(
            "ref", "readonly", "out", "in", "scoped");

    private final List<GraphNode> nodes = new ArrayList<>();
    /** Direct edges (CONTAINS) with final targets. */
    private final List<GraphEdge> edges = new ArrayList<>();
    /** Structural edges whose target still has to be resolved in {@link #build()}. */
    private final List<RawEdge> rawEdges = new ArrayList<>();
    /** Calls whose receiver still has to be resolved in {@link #build()}. */
    private final List<RawCall> rawCalls = new ArrayList<>();

    // Symbol index, accumulated over all files of the run.
    private final Map<String, Set<String>> simpleNameToFqns = new LinkedHashMap<>();
    private final Set<String> declaredFqns = new LinkedHashSet<>();
    /** FQNs of declared interfaces: a base-list entry pointing at one is an IMPLEMENTS, not an EXTENDS. */
    private final Set<String> interfaceFqns = new LinkedHashSet<>();
    /** Method/constructor index: container FQN -> member name -> candidates. */
    private final Map<String, Map<String, List<CallTarget>>> methodIndex = new LinkedHashMap<>();
    /** Field/property types: container FQN -> member name -> declared type text. */
    private final Map<String, Map<String, String>> fieldTypes = new LinkedHashMap<>();
    /** Raw first base type per type FQN, used for {@code base.Method()} receivers. */
    private final Map<String, String> firstBaseRaw = new LinkedHashMap<>();

    private Path rootDir;

    // Per-file state (reset in beginRun / process).
    private String currentNamespace = "";
    /** Enclosing type names, outermost first. */
    private final Deque<String> typeNames = new ArrayDeque<>();
    /** Enclosing type FQNs, outermost first (parallel to {@link #typeNames}). */
    private final Deque<String> typeFqns = new ArrayDeque<>();
    private String relFile;
    private final List<String> fileUsings = new ArrayList<>();
    private final Map<String, String> fileAliases = new LinkedHashMap<>();

    private enum TypeKind { CLASS, STRUCT, INTERFACE, RECORD, UNION, ENUM, DELEGATE }

    private record FileScope(String namespace, List<String> usings, Map<String, String> aliases) {
    }

    private record RawEdge(String source, String rawTarget, EdgeType type, FileScope scope) {
    }

    /** A project-internal method/constructor node plus its parameter count. */
    private record CallTarget(String id, int arity) {
    }

    /** A call whose receiver is resolved against the symbol index in {@link #build()}. */
    private record RawCall(String source, String rawReceiver, String name, int arity,
                           boolean constructor, FileScope scope) {
    }

    @Override
    public boolean matches(File f) {
        return PxFileType.C_SHARP_CODE.matches(f);
    }

    @Override
    public void beginRun(Path projectRoot) {
        nodes.clear();
        edges.clear();
        rawEdges.clear();
        rawCalls.clear();
        simpleNameToFqns.clear();
        declaredFqns.clear();
        interfaceFqns.clear();
        methodIndex.clear();
        fieldTypes.clear();
        firstBaseRaw.clear();
        typeNames.clear();
        typeFqns.clear();
        fileUsings.clear();
        fileAliases.clear();
        currentNamespace = "";
        relFile = null;
        this.rootDir = projectRoot == null ? null : projectRoot.toAbsolutePath().normalize();
    }

    @Override
    public void process(File f) {
        try {
            String text = Files.readString(f.toPath(), StandardCharsets.UTF_8);
            relFile = relFile(f);
            currentNamespace = "";
            typeNames.clear();
            fileUsings.clear();
            fileAliases.clear();
            walkCompilationUnit(parse(text));
        } catch (Exception e) {
            // Never abort the walk on a single bad file.
            log.warning("Could not process file for code graph " + f.getAbsolutePath() + ": " + e.getMessage());
        }
    }

    @Override
    public CodeGraph build() {
        Map<String, GraphNode> byId = new LinkedHashMap<>();
        for (GraphNode n : nodes) {
            byId.putIfAbsent(n.id(), n);
        }

        List<GraphEdge> resolved = new ArrayList<>(edges);
        for (RawEdge re : rawEdges) {
            String target = resolve(re.rawTarget(), re.scope());
            if (target == null) {
                if (re.type() == EdgeType.ANNOTATION) {
                    // C# conventions: [MyAttr] may refer to class MyAttrAttribute.
                    target = resolve(re.rawTarget() + "Attribute", re.scope());
                }
            }
            if (target == null || target.isBlank()) {
                continue;
            }
            // Base-list edges are positional at parse time (first = EXTENDS, rest =
            // IMPLEMENTS), but only the resolved target knows what it really is: an
            // interface is implemented, a declared class is extended. Interface-to-interface
            // inheritance stays EXTENDS.
            EdgeType type = re.type();
            if (type == EdgeType.EXTENDS || type == EdgeType.IMPLEMENTS) {
                if (interfaceFqns.contains(target) && !interfaceFqns.contains(re.source())) {
                    type = EdgeType.IMPLEMENTS;
                } else if (declaredFqns.contains(target) && !interfaceFqns.contains(target)) {
                    type = EdgeType.EXTENDS;
                }
            }
            resolved.add(new GraphEdge(re.source(), target, type, !byId.containsKey(target)));
        }

        for (RawCall rc : rawCalls) {
            String target = resolveCall(rc);
            if (target == null || target.isBlank()) {
                continue;
            }
            // Call targets only ever come from the project-internal method index.
            resolved.add(new GraphEdge(rc.source(), target, EdgeType.CALL, !byId.containsKey(target)));
        }

        List<GraphEdge> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (GraphEdge e : resolved) {
            if (e.target() == null || e.target().isBlank()) {
                continue;
            }
            if (seen.add(edgeKey(e.source(), e.target(), e.type()))) {
                result.add(new GraphEdge(e.source(), e.target(), e.type(), !byId.containsKey(e.target())));
            }
        }
        return new CodeGraph(List.copyOf(byId.values()), List.copyOf(result));
    }

    // ------------------------------------------------------------------
    // Parsing / tree walk
    // ------------------------------------------------------------------

    private CSharpParser.Compilation_unitContext parse(String text) {
        CSharpLexer lexer = new CSharpLexer(CharStreams.fromString(text));
        CommonTokenStream tokens = new CommonTokenStream(lexer);
        CSharpParser parser = new CSharpParser(tokens);
        parser.removeErrorListeners();
        return parser.compilation_unit();
    }

    private void walkCompilationUnit(CSharpParser.Compilation_unitContext tree) {
        // Usings may appear both at file level and inside namespaces; harvest them all up
        // front so resolution sees the complete file scope regardless of declaration order.
        collectUsings(tree);
        for (CSharpParser.Member_declarationContext m : tree.member_declaration()) {
            walkMember(m);
        }
    }

    private void collectUsings(ParseTree node) {
        if (node == null) {
            return;
        }
        if (node instanceof CSharpParser.Using_directiveContext ctx) {
            handleUsing(ctx);
            return;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            collectUsings(node.getChild(i));
        }
    }

    private void handleUsing(CSharpParser.Using_directiveContext ctx) {
        if (ctx.type() == null) {
            return;
        }
        String target = stripGlobalPrefix(ctx.type().getText());
        if (ctx.name_equals() != null) {
            String alias = ctx.name_equals().identifier_name().getText();
            fileAliases.put(alias, target);
        } else {
            // Namespace usings and `using static Type` both serve resolution only.
            fileUsings.add(target);
        }
    }

    private void walkMember(CSharpParser.Member_declarationContext m) {
        if (m.base_namespace_declaration() != null) {
            walkNamespace(m.base_namespace_declaration());
        } else if (m.base_type_declaration() != null) {
            walkTypeLike(m.base_type_declaration());
        } else if (m.delegate_declaration() != null) {
            registerDelegate(m.delegate_declaration());
        } else if (m.base_method_declaration() != null) {
            walkMethodLike(m.base_method_declaration());
        } else if (m.base_field_declaration() != null) {
            walkFieldLike(m.base_field_declaration());
        } else if (m.base_property_declaration() != null) {
            walkPropertyLike(m.base_property_declaration());
        }
    }

    private void walkNamespace(CSharpParser.Base_namespace_declarationContext ctx) {
        String name;
        List<CSharpParser.Member_declarationContext> members;
        if (ctx.namespace_declaration() != null) {
            CSharpParser.Namespace_declarationContext n = ctx.namespace_declaration();
            name = n.name().getText();
            members = n.member_declaration();
        } else {
            CSharpParser.File_scoped_namespace_declarationContext n = ctx.file_scoped_namespace_declaration();
            name = n.name().getText();
            members = n.member_declaration();
        }
        String saved = currentNamespace;
        currentNamespace = currentNamespace.isEmpty() ? name : currentNamespace + "." + name;
        for (CSharpParser.Member_declarationContext m : members) {
            walkMember(m);
        }
        currentNamespace = saved;
    }

    private void walkTypeLike(CSharpParser.Base_type_declarationContext bt) {
        if (bt.enum_declaration() != null) {
            CSharpParser.Enum_declarationContext e = bt.enum_declaration();
            registerType(e.IDENTIFIER_TOKEN().getText(), e.attribute_list(),
                    e.base_list(), TypeKind.ENUM, List.of());
        } else if (bt.type_declaration() != null) {
            CSharpParser.Type_declarationContext td = bt.type_declaration();
            if (td.class_declaration() != null) {
                CSharpParser.Class_declarationContext c = td.class_declaration();
                registerType(c.IDENTIFIER_TOKEN().getText(), c.attribute_list(),
                        c.base_list(), TypeKind.CLASS, c.member_declaration());
            } else if (td.struct_declaration() != null) {
                CSharpParser.Struct_declarationContext c = td.struct_declaration();
                registerType(c.IDENTIFIER_TOKEN().getText(), c.attribute_list(),
                        c.base_list(), TypeKind.STRUCT, c.member_declaration());
            } else if (td.interface_declaration() != null) {
                CSharpParser.Interface_declarationContext c = td.interface_declaration();
                registerType(c.IDENTIFIER_TOKEN().getText(), c.attribute_list(),
                        c.base_list(), TypeKind.INTERFACE, c.member_declaration());
            } else if (td.record_declaration() != null) {
                CSharpParser.Record_declarationContext c = td.record_declaration();
                registerType(c.IDENTIFIER_TOKEN().getText(), c.attribute_list(),
                        c.base_list(), TypeKind.RECORD, c.member_declaration());
            } else if (td.union_declaration() != null) {
                CSharpParser.Union_declarationContext c = td.union_declaration();
                registerType(c.IDENTIFIER_TOKEN().getText(), c.attribute_list(),
                        c.base_list(), TypeKind.UNION, c.member_declaration());
            }
        }
    }

    /** Delegates are treated as types with return/parameter edges but no member nodes. */
    private void registerDelegate(CSharpParser.Delegate_declarationContext ctx) {
        TerminalNode nameNode = ctx.IDENTIFIER_TOKEN();
        if (nameNode == null) {
            return;
        }
        String id = registerType(nameNode.getText(), ctx.attribute_list(), null,
                TypeKind.DELEGATE, List.of());
        if (id != null) {
            attributes(ctx.attribute_list(), id);
            addTypeEdges(id, ctx.type(), EdgeType.RETURN);
            parameterEdges(id, ctx.parameter_list());
        }
    }

    /**
     * Registers a type node, its attributes and base-list edges, then walks its members
     * with the type on the scope stack. Returns the type FQN.
     */
    private String registerType(String name,
                                List<CSharpParser.Attribute_listContext> attributeLists,
                                CSharpParser.Base_listContext baseList,
                                TypeKind kind,
                                List<CSharpParser.Member_declarationContext> members) {
        typeNames.addLast(name);
        String fqn = fqn();
        typeFqns.addLast(fqn);
        indexType(fqn, name);
        if (kind == TypeKind.INTERFACE) {
            interfaceFqns.add(fqn);
        }
        nodes.add(GraphNode.type(fqn, relFile, LANGUAGE));
        attributes(attributeLists, fqn);
        baseEdges(fqn, baseList, kind);
        for (CSharpParser.Member_declarationContext m : members) {
            walkMember(m);
        }
        typeFqns.removeLast();
        typeNames.removeLast();
        return fqn;
    }

    private void indexType(String fqn, String simpleName) {
        declaredFqns.add(fqn);
        simpleNameToFqns.computeIfAbsent(simpleName, k -> new LinkedHashSet<>()).add(fqn);
    }

    // ------------------------------------------------------------------
    // Members: nodes, CONTAINS, and structural edges
    // ------------------------------------------------------------------

    private void walkMethodLike(CSharpParser.Base_method_declarationContext ctx) {
        if (ctx.method_declaration() != null) {
            CSharpParser.Method_declarationContext m = ctx.method_declaration();
            TerminalNode nameNode = m.IDENTIFIER_TOKEN();
            if (nameNode == null) {
                return;
            }
            int arity = m.parameter_list() == null ? 0 : m.parameter_list().parameter().size();
            String id = registerMember(nameNode.getText(),
                    nameNode.getText() + "(" + CSharpMemberIds.paramListText(m.parameter_list()) + ")",
                    arity);
            if (id != null) {
                attributes(m.attribute_list(), id);
                addTypeEdges(id, m.type(), EdgeType.RETURN);
                parameterEdges(id, m.parameter_list());
                collectCalls(id, m.block(), m.arrow_expression_clause(), m.parameter_list());
            }
        } else if (ctx.constructor_declaration() != null) {
            CSharpParser.Constructor_declarationContext c = ctx.constructor_declaration();
            TerminalNode nameNode = c.IDENTIFIER_TOKEN();
            if (nameNode == null) {
                return;
            }
            int arity = c.parameter_list() == null ? 0 : c.parameter_list().parameter().size();
            String id = registerMember(nameNode.getText(),
                    nameNode.getText() + "(" + CSharpMemberIds.paramListText(c.parameter_list()) + ")",
                    arity);
            if (id != null) {
                attributes(c.attribute_list(), id);
                parameterEdges(id, c.parameter_list());
                collectCalls(id, c.block(), c.arrow_expression_clause(), c.parameter_list());
            }
        }
    }

    private void walkFieldLike(CSharpParser.Base_field_declarationContext ctx) {
        String source = fqn();
        if (source.isEmpty()) {
            return;
        }
        if (ctx.field_declaration() != null) {
            CSharpParser.Field_declarationContext f = ctx.field_declaration();
            attributes(f.attribute_list(), source);
            if (f.variable_declaration() != null) {
                addTypeEdges(source, f.variable_declaration().type(), EdgeType.FIELD);
                indexFieldTypes(source, f.variable_declaration());
            }
        } else if (ctx.event_field_declaration() != null) {
            CSharpParser.Event_field_declarationContext e = ctx.event_field_declaration();
            attributes(e.attribute_list(), source);
            if (e.variable_declaration() != null) {
                addTypeEdges(source, e.variable_declaration().type(), EdgeType.FIELD);
                indexFieldTypes(source, e.variable_declaration());
            }
        }
    }

    private void walkPropertyLike(CSharpParser.Base_property_declarationContext ctx) {
        String source = fqn();
        if (source.isEmpty()) {
            return;
        }
        if (ctx.property_declaration() != null) {
            CSharpParser.Property_declarationContext p = ctx.property_declaration();
            attributes(p.attribute_list(), source);
            addTypeEdges(source, p.type(), EdgeType.FIELD);
            if (p.IDENTIFIER_TOKEN() != null && p.type() != null) {
                indexFieldType(source, p.IDENTIFIER_TOKEN().getText(), p.type().getText());
            }
        } else if (ctx.event_declaration() != null) {
            CSharpParser.Event_declarationContext e = ctx.event_declaration();
            attributes(e.attribute_list(), source);
            addTypeEdges(source, e.type(), EdgeType.FIELD);
        } else if (ctx.indexer_declaration() != null) {
            CSharpParser.Indexer_declarationContext i = ctx.indexer_declaration();
            attributes(i.attribute_list(), source);
            addTypeEdges(source, i.type(), EdgeType.FIELD);
        }
    }

    /** Registers a method/constructor node plus the {@code CONTAINS} edge from its type. */
    private String registerMember(String name, String idSuffix, int arity) {
        String container = fqn();
        if (container.isEmpty()) {
            return null; // members always have a declaring type
        }
        String id = container + "." + idSuffix;
        nodes.add(GraphNode.method(id, relFile, LANGUAGE));
        edges.add(new GraphEdge(container, id, EdgeType.CONTAINS, false));
        methodIndex.computeIfAbsent(container, k -> new LinkedHashMap<>())
                .computeIfAbsent(name, k -> new ArrayList<>())
                .add(new CallTarget(id, arity));
        return id;
    }

    private void indexFieldTypes(String container, CSharpParser.Variable_declarationContext decl) {
        if (decl.type() == null) {
            return;
        }
        String type = decl.type().getText();
        for (CSharpParser.Variable_declaratorContext declarator : decl.variable_declarator()) {
            if (declarator.IDENTIFIER_TOKEN() != null) {
                indexFieldType(container, declarator.IDENTIFIER_TOKEN().getText(), type);
            }
        }
    }

    private void indexFieldType(String container, String name, String type) {
        fieldTypes.computeIfAbsent(container, k -> new LinkedHashMap<>()).put(name, type);
    }

    // ------------------------------------------------------------------
    // CALL collection
    // ------------------------------------------------------------------

    private void collectCalls(String sourceId,
                              CSharpParser.BlockContext block,
                              CSharpParser.Arrow_expression_clauseContext arrow,
                              CSharpParser.Parameter_listContext parameters) {
        org.antlr.v4.runtime.ParserRuleContext body = block != null ? block : arrow;
        if (body == null) {
            return;
        }
        Map<String, String> locals = new LinkedHashMap<>();
        if (parameters != null) {
            for (CSharpParser.ParameterContext p : parameters.parameter()) {
                if (p.type() != null && p.IDENTIFIER_TOKEN() != null) {
                    locals.put(p.IDENTIFIER_TOKEN().getText(), p.type().getText());
                }
            }
        }

        List<CSharpParser.Variable_declarationContext> declarations = new ArrayList<>();
        collectAll(body, CSharpParser.Variable_declarationContext.class, declarations);
        for (CSharpParser.Variable_declarationContext vd : declarations) {
            if (vd.type() == null) {
                continue;
            }
            for (CSharpParser.Variable_declaratorContext declarator : vd.variable_declarator()) {
                if (declarator.IDENTIFIER_TOKEN() != null) {
                    locals.put(declarator.IDENTIFIER_TOKEN().getText(), vd.type().getText());
                }
            }
        }

        List<CSharpParser.Declaration_expressionContext> declExprs = new ArrayList<>();
        collectAll(body, CSharpParser.Declaration_expressionContext.class, declExprs);
        for (CSharpParser.Declaration_expressionContext decl : declExprs) {
            // The grammar also parses `Type name = ...` as a declaration expression.
            if (decl.type() != null && decl.variable_designation() != null
                    && decl.variable_designation().single_variable_designation() != null) {
                locals.put(decl.variable_designation().single_variable_designation().getText(),
                        decl.type().getText());
            }
        }

        String container = fqn();
        FileScope scope = new FileScope(currentNamespace,
                List.copyOf(fileUsings), Map.copyOf(fileAliases));

        // Method calls with an argument list: `expr '(' args ')'`.
        List<CSharpParser.ExpressionContext> expressions = new ArrayList<>();
        collectAll(body, CSharpParser.ExpressionContext.class, expressions);
        for (CSharpParser.ExpressionContext call : expressions) {
            if (call.argument_list() == null || call.expression().isEmpty()) {
                continue;
            }
            CSharpParser.ExpressionContext callee = call.expression(0);
            String name;
            String rawReceiver;
            if (callee.simple_name() != null) {
                name = callee.simple_name().getText();
                rawReceiver = receiverType(
                        callee.expression().isEmpty() ? null : callee.expression(0),
                        container, locals);
            } else {
                // The grammar parses `h.Value(1)` / `Helper.Static(1)` as a qualified
                // type name, so split the callee text into receiver and method name.
                String[] rn = splitCallName(callee.getText());
                if (rn == null) {
                    continue; // chained calls, indexers, conditionals, ...
                }
                name = rn[1];
                rawReceiver = rn[0] == null ? container : receiverType(rn[0], container, locals);
            }
            if (rawReceiver == null) {
                continue;
            }
            int arity = call.argument_list().argument().size();
            rawCalls.add(new RawCall(sourceId, rawReceiver, name, arity, false, scope));
        }

        // Zero-argument calls are parsed as a declaration_expression with an empty
        // parenthesized designation (`B()` -> type B, designation `()`).
        for (CSharpParser.Declaration_expressionContext decl : declExprs) {
            if (decl.variable_designation() == null
                    || decl.variable_designation().parenthesized_variable_designation() == null
                    || decl.type() == null) {
                continue;
            }
            String[] rn = splitCallName(decl.type().getText());
            if (rn == null) {
                continue;
            }
            String rawReceiver = rn[0] == null ? container : receiverType(rn[0], container, locals);
            if (rawReceiver == null) {
                continue;
            }
            rawCalls.add(new RawCall(sourceId, rawReceiver, rn[1], 0, false, scope));
        }

        // Constructor calls: every explicit `new Type(...)` in the body.
        List<CSharpParser.Object_creation_expressionContext> creations = new ArrayList<>();
        collectAll(body, CSharpParser.Object_creation_expressionContext.class, creations);
        for (CSharpParser.Object_creation_expressionContext oce : creations) {
            if (oce.type() == null) {
                continue;
            }
            String typeText = oce.type().getText();
            String clean = cleanTypeName(typeText);
            if (clean == null || clean.isEmpty()) {
                continue;
            }
            int arity = oce.argument_list() == null ? 0 : oce.argument_list().argument().size();
            rawCalls.add(new RawCall(sourceId, typeText, simpleName(clean), arity, true, scope));
        }
    }

    /** Recursively collects every node of the given rule type (ANTLR's getRuleContexts only scans direct children). */
    private static <T extends org.antlr.v4.runtime.ParserRuleContext> void collectAll(
            ParseTree node, Class<T> type, List<T> out) {
        if (node == null) {
            return;
        }
        if (type.isInstance(node)) {
            out.add(type.cast(node));
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            collectAll(node.getChild(i), type, out);
        }
    }

    /**
     * Splits a parsed callee text into {@code [receiver, methodName]}; {@code receiver} is
     * {@code null} for an unqualified call. Returns {@code null} for unsupported shapes.
     */
    private static String[] splitCallName(String text) {
        if (text == null || text.isEmpty() || text.contains("(") || text.contains(")")
                || text.contains("?") || text.contains("[") || text.contains("->")) {
            return null;
        }
        int dot = text.lastIndexOf('.');
        String receiver = dot < 0 ? null : text.substring(0, dot);
        String name = dot < 0 ? text : text.substring(dot + 1);
        int lt = name.indexOf('<');
        if (lt >= 0) {
            name = name.substring(0, lt);
        }
        if (!isPlainIdentifier(name)) {
            return null;
        }
        return new String[]{receiver, name};
    }

    /**
     * Determines the (still unresolved) receiver type of a call, or {@code null} when the
     * receiver cannot be typed precisely enough (precision-first).
     */
    private String receiverType(CSharpParser.ExpressionContext receiver,
                                String container,
                                Map<String, String> locals) {
        if (receiver == null) {
            return container;
        }
        // new Type(...) as the receiver of a chain: use the created type.
        if (receiver.getChildCount() == 1
                && receiver.getChild(0) instanceof CSharpParser.Base_object_creation_expressionContext created
                && created.object_creation_expression() != null
                && created.object_creation_expression().type() != null) {
            return created.object_creation_expression().type().getText();
        }
        return receiverType(receiver.getText(), container, locals);
    }

    /** Resolves a receiver text to a raw type name (local, field, or type), or {@code null}. */
    private String receiverType(String text, String container, Map<String, String> locals) {
        if (text == null) {
            return container;
        }
        if ("this".equals(text)) {
            return container;
        }
        if ("base".equals(text)) {
            return firstBaseRaw.get(container);
        }
        if (isPlainIdentifier(text)) {
            String localType = locals.get(text);
            if (localType != null) {
                return localType;
            }
            // Field/property of the enclosing types, innermost first.
            for (java.util.Iterator<String> it = typeFqns.descendingIterator(); it.hasNext(); ) {
                Map<String, String> fields = fieldTypes.get(it.next());
                if (fields != null && fields.containsKey(text)) {
                    return fields.get(text);
                }
            }
            // Otherwise the identifier is treated as a type name.
            return text;
        }
        // A qualified name used as a receiver is treated as a (possibly external) type.
        if (text.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")) {
            return text;
        }
        return null;
    }

    private static boolean isPlainIdentifier(String text) {
        return text != null && text.matches("@?[A-Za-z_][A-Za-z0-9_]*");
    }

    // ------------------------------------------------------------------
    // Structural edge helpers
    // ------------------------------------------------------------------

    private void baseEdges(String source, CSharpParser.Base_listContext baseList, TypeKind kind) {
        if (baseList == null) {
            return;
        }
        List<CSharpParser.Base_typeContext> bases = baseList.base_type();
        for (int i = 0; i < bases.size(); i++) {
            String raw = baseTypeText(bases.get(i));
            if (raw == null) {
                continue;
            }
            EdgeType type;
            if (kind == TypeKind.INTERFACE) {
                type = EdgeType.EXTENDS;
            } else if (kind == TypeKind.ENUM) {
                type = EdgeType.IMPLEMENTS;
            } else {
                type = (i == 0) ? EdgeType.EXTENDS : EdgeType.IMPLEMENTS;
                if (i == 0) {
                    firstBaseRaw.put(source, raw);
                }
            }
            addRaw(source, raw, type);
        }
    }

    private static String baseTypeText(CSharpParser.Base_typeContext bt) {
        if (bt == null) {
            return null;
        }
        if (bt.primary_constructor_base_type() != null
                && bt.primary_constructor_base_type().type() != null) {
            return bt.primary_constructor_base_type().type().getText();
        }
        if (bt.simple_base_type() != null && bt.simple_base_type().type() != null) {
            return bt.simple_base_type().type().getText();
        }
        return null;
    }

    /**
     * Adds the primary type edge (FIELD/PARAM/RETURN) and {@code GENERIC_ARG} edges for
     * every type argument found in the type (including nested lists).
     */
    private void addTypeEdges(String source, CSharpParser.TypeContext type, EdgeType primary) {
        if (type == null) {
            return;
        }
        addRaw(source, type.getText(), primary);
        List<CSharpParser.Type_argument_listContext> args = new ArrayList<>();
        collectTypeArguments(type, args);
        for (CSharpParser.Type_argument_listContext argList : args) {
            for (CSharpParser.TypeContext arg : argList.type()) {
                addRaw(source, arg.getText(), EdgeType.GENERIC_ARG);
            }
        }
    }

    private static void collectTypeArguments(ParseTree node,
                                             List<CSharpParser.Type_argument_listContext> out) {
        if (node == null) {
            return;
        }
        if (node instanceof CSharpParser.Type_argument_listContext tal) {
            out.add(tal);
            return;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            collectTypeArguments(node.getChild(i), out);
        }
    }

    private void parameterEdges(String source, CSharpParser.Parameter_listContext parameterList) {
        if (parameterList == null) {
            return;
        }
        for (CSharpParser.ParameterContext p : parameterList.parameter()) {
            addTypeEdges(source, p.type(), EdgeType.PARAM);
        }
    }

    private void attributes(List<CSharpParser.Attribute_listContext> attributeLists, String source) {
        if (attributeLists == null || source == null || source.isEmpty()) {
            return;
        }
        for (CSharpParser.Attribute_listContext list : attributeLists) {
            for (CSharpParser.AttributeContext attribute : list.attribute()) {
                if (attribute.name() != null) {
                    addRaw(source, attribute.name().getText(), EdgeType.ANNOTATION);
                }
            }
        }
    }

    private void addRaw(String source, String rawTarget, EdgeType type) {
        if (source == null || source.isEmpty() || rawTarget == null || rawTarget.isBlank()) {
            return;
        }
        FileScope scope = new FileScope(currentNamespace,
                List.copyOf(fileUsings), Map.copyOf(fileAliases));
        rawEdges.add(new RawEdge(source, rawTarget, type, scope));
    }

    // ------------------------------------------------------------------
    // Name resolution
    // ------------------------------------------------------------------

    /** Resolves a raw type name to a declared project FQN, or {@code null} if not certain. */
    private String resolve(String raw, FileScope scope) {        String name = cleanTypeName(raw);
        if (name == null || name.isEmpty() || PREDEFINED.contains(name)) {
            return null;
        }
        if (declaredFqns.contains(name)) {
            return name;
        }
        // Alias on the first segment.
        int dot = name.indexOf('.');
        String first = (dot < 0) ? name : name.substring(0, dot);
        String aliasTarget = scope.aliases().get(first);
        if (aliasTarget != null) {
            String rest = (dot < 0) ? "" : name.substring(dot);
            name = aliasTarget + rest;
            if (declaredFqns.contains(name)) {
                return name;
            }
        }
        // Relative to the declaring namespace.
        if (!scope.namespace().isEmpty()) {
            String candidate = scope.namespace() + "." + name;
            if (declaredFqns.contains(candidate)) {
                return candidate;
            }
        }
        // Relative to any using.
        for (String using : scope.usings()) {
            String candidate = using + "." + name;
            if (declaredFqns.contains(candidate)) {
                return candidate;
            }
        }
        // Unique simple name across the project.
        String simple = simpleName(name);
        Set<String> hits = simpleNameToFqns.get(simple);
        if (hits != null && hits.size() == 1) {
            return hits.iterator().next();
        }
        return null;
    }

    /**
     * Resolves a raw call to exactly one project-internal call target, or {@code null} if the
     * receiver/name/arity combination is unknown or ambiguous (precision-first).
     */
    private String resolveCall(RawCall rc) {
        String fqn = resolve(rc.rawReceiver(), rc.scope());
        if (fqn == null) {
            return null;
        }
        Map<String, List<CallTarget>> byName = methodIndex.get(fqn);
        List<CallTarget> all = (byName == null) ? null : byName.get(rc.name());
        List<CallTarget> matches = (all == null) ? List.of()
                : all.stream().filter(t -> t.arity() == rc.arity()).toList();
        if (matches.size() == 1) {
            return matches.get(0).id();
        }
        if (matches.isEmpty() && rc.constructor() && (all == null || all.isEmpty())
                && declaredFqns.contains(fqn)) {
            // No explicit constructor node in the project -> fall back to the type node.
            return fqn;
        }
        return null;
    }

    /**
     * Reduces a raw type text to its base name: strips {@code global::}, generic arguments,
     * array ranks, nullable/pointer markers and {@code ref}/{@code in}/{@code out} prefixes.
     */
    private static String cleanTypeName(String raw) {
        if (raw == null) {
            return null;
        }
        String s = stripGlobalPrefix(raw.trim());
        if (s.startsWith("delegate*")) {
            return null;
        }
        int lt = s.indexOf('<');
        if (lt >= 0) {
            s = s.substring(0, lt);
        }
        s = s.replace("?", "").replace("*", "");
        s = s.replaceAll("\\[[^\\]]*]", "");
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String prefix : TYPE_PREFIXES) {
                if (s.startsWith(prefix + " ")) {
                    s = s.substring(prefix.length() + 1).trim();
                    changed = true;
                }
            }
        }
        s = s.trim();
        if (s.isEmpty() || s.startsWith("(") || s.contains("(")) {
            return null;
        }
        return s;
    }

    private static String stripGlobalPrefix(String s) {
        if (s == null) {
            return null;
        }
        return s.startsWith("global::") ? s.substring("global::".length()) : s;
    }

    private static String simpleName(String fqn) {
        int dot = fqn.lastIndexOf('.');
        return dot < 0 ? fqn : fqn.substring(dot + 1);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Dot-joins the current namespace and the type scope stack (outermost first). */
    private String fqn() {
        List<String> parts = new ArrayList<>();
        if (!currentNamespace.isEmpty()) {
            parts.add(currentNamespace);
        }
        parts.addAll(typeNames);
        return String.join(".", parts);
    }

    private String relFile(File f) {
        Path abs = f.toPath().toAbsolutePath().normalize();
        Path rel;
        if (rootDir == null) {
            rel = abs;
        } else {
            try {
                rel = rootDir.relativize(abs);
            } catch (IllegalArgumentException e) {
                rel = abs;
            }
        }
        return rel.toString().replace(File.separatorChar, '/');
    }

    private static String edgeKey(String source, String target, EdgeType type) {
        return source + "\u0000" + target + "\u0000" + type;
    }
}
