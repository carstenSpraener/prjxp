package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicFileModel;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicMember;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicTokenizer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves the call sites of every member to {@code CALL} edges (method → method, or method →
 * type for a constructor) using the five resolution stages of the phase document.
 *
 * <p>Resolution is deliberately conservative: a call site that is unresolvable (framework
 * member, unknown receiver) or ambiguous (overloads, a redefinition in the supertype chain,
 * an ambiguous unqualified name) produces <em>no</em> edge — never a guessed one. Self edges
 * (a member calling itself) are dropped. {@code Handles}/{@code AddHandler}/{@code AddressOf}/
 * {@code RemoveHandler} statements produce no edge.
 *
 * <p>The result is deterministic: deduplicated by {@code (source, target)} and sorted by
 * {@code (type, source, target)}.
 */
public final class VisualBasicCallResolver {

    private static final Logger log = Logger.getLogger(VisualBasicCallResolver.class.getName());

    /** A type name optionally followed by a {@code (Of ...)} generic argument list. */
    private static final String TYPE = "[A-Za-z_][\\w.]*" + "(?:\\s*\\(\\s*Of\\s+[^)]*\\))?";

    private static final Pattern NEW_PATTERN = Pattern.compile("\\bNew\\s+(" + TYPE + ")", Pattern.CASE_INSENSITIVE);
    private static final Pattern DOTTED_PATTERN = Pattern.compile(
            "(Me|MyBase|MyClass|[A-Za-z_]\\w*)\\s*\\.\\s*([A-Za-z_]\\w*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern WITH_RELATIVE_PATTERN = Pattern.compile(
            "(?<![\\w.])\\.\\s*([A-Za-z_]\\w*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern BARE_PATTERN = Pattern.compile(
            "^\\s*(?:Call\\s+)?([A-Za-z_]\\w*)\\s*(?:\\(|\\s|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern WITH_PATTERN = Pattern.compile("With\\s+(.+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern END_WITH_PATTERN = Pattern.compile("^\\s*End\\s+With\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern EVENT_WIRING_PATTERN = Pattern.compile(
            "\\b(?:AddHandler|RemoveHandler|AddressOf)\\b", Pattern.CASE_INSENSITIVE);

    /** VB keywords and statement starters that are never a called member name. */
    private static final Set<String> KEYWORDS = Set.copyOf(List.of(
            "if", "then", "else", "end", "for", "each", "next", "while", "do", "loop",
            "select", "case", "try", "catch", "finally", "return", "dim", "redim", "static",
            "const", "set", "let", "with", "call", "new", "throw", "exit", "continue",
            "goto", "on", "error", "resume", "function", "sub", "property", "class",
            "module", "interface", "structure", "implements", "inherits", "option",
            "imports", "attribute", "declare", "handles", "byval", "byref", "optional",
            "paramarray", "nothing", "true", "false", "me", "mybase", "myclass"));

    private final VisualBasicSymbolIndex index;
    private final VisualBasicTypeResolver typeResolver;

    public VisualBasicCallResolver(VisualBasicSymbolIndex index, VisualBasicTypeResolver typeResolver) {
        this.index = index;
        this.typeResolver = typeResolver;
    }

    /** All CALL edges of the project, deduplicated by {@code (source, target)} and sorted. */
    public List<GraphEdge> resolve() {
        Set<GraphEdge> edges = new LinkedHashSet<>();
        // group the members by file so each file's logical lines are computed exactly once
        Map<String, List<VisualBasicMemberEntry>> membersByFile = new LinkedHashMap<>();
        for (VisualBasicMemberEntry memberEntry : index.members()) {
            membersByFile.computeIfAbsent(memberEntry.relFile(), k -> new ArrayList<>()).add(memberEntry);
        }
        for (Map.Entry<String, List<VisualBasicMemberEntry>> fileEntry : membersByFile.entrySet()) {
            Optional<VisualBasicFileModel> modelOpt = index.modelByRelFile(fileEntry.getKey());
            if (modelOpt.isEmpty()) {
                continue;
            }
            VisualBasicFileModel model = modelOpt.get();
            List<String> logicalLines = VisualBasicTokenizer.logicalLines(model.lines());
            for (VisualBasicMemberEntry memberEntry : fileEntry.getValue()) {
                Optional<VisualBasicTypeEntry> typeEntryOpt = index.typeById(memberEntry.typeId());
                if (typeEntryOpt.isPresent()) {
                    resolveMember(typeEntryOpt.get(), memberEntry, model, logicalLines, edges);
                }
            }
        }
        List<GraphEdge> sorted = new ArrayList<>(edges);
        sorted.sort(Comparator.comparing(GraphEdge::type)
                .thenComparing(GraphEdge::source)
                .thenComparing(GraphEdge::target));
        return sorted;
    }

    /** Resolves every call site of one member and adds the resulting edges. */
    private void resolveMember(VisualBasicTypeEntry typeEntry, VisualBasicMemberEntry memberEntry,
                               VisualBasicFileModel model, List<String> logicalLines, Set<GraphEdge> edges) {
        VisualBasicMember member = memberEntry.member();
        VisualBasicMemberScope scope = VisualBasicMemberScope.of(model, typeEntry.type(), member, index, logicalLines);

        String sourceNodeId = memberEntry.nodeId();
        Deque<String> withStack = new ArrayDeque<>();

        for (int line = member.startLine() + 1; line < member.endLine() && line < logicalLines.size(); line++) {
            String logical = logicalLines.get(line);
            if (logical.isEmpty()) {
                continue;   // a continuation of the previous physical line
            }
            for (String statement : VisualBasicTokenizer.statements(logical)) {
                processStatement(statement, line, scope, withStack, sourceNodeId, edges);
            }
        }
    }

    /** Maintains the {@code With} stack and resolves the call sites of one statement. */
    private void processStatement(String statement, int line, VisualBasicMemberScope scope,
                                  Deque<String> withStack, String sourceNodeId, Set<GraphEdge> edges) {
        Matcher withMatcher = WITH_PATTERN.matcher(statement);
        if (withMatcher.matches()) {
            withStack.push(withMatcher.group(1).trim());
            return;
        }
        if (END_WITH_PATTERN.matcher(statement).find()) {
            if (!withStack.isEmpty()) {
                withStack.pop();
            }
            return;
        }
        if (EVENT_WIRING_PATTERN.matcher(statement).find()) {
            return;   // Handles / AddHandler / AddressOf / RemoveHandler: no edge
        }

        for (VisualBasicCallSite site : extractSites(statement, line, withStack)) {
            Optional<String> target = resolveTarget(site, scope, withStack);
            if (target.isPresent() && !target.get().equals(sourceNodeId)) {
                edges.add(new GraphEdge(sourceNodeId, target.get(), EdgeType.CALL, false));
            }
        }
    }

    /** Extracts every call site of a masked statement. */
    private List<VisualBasicCallSite> extractSites(String statement, int line, Deque<String> withStack) {
        List<VisualBasicCallSite> sites = new ArrayList<>();

        Matcher newMatcher = NEW_PATTERN.matcher(statement);
        while (newMatcher.find()) {
            sites.add(new VisualBasicCallSite("New", newMatcher.group(1), false, line));
        }

        Matcher dottedMatcher = DOTTED_PATTERN.matcher(statement);
        while (dottedMatcher.find()) {
            String name = dottedMatcher.group(2);
            if (isKeyword(name)) {
                continue;
            }
            boolean parenless = !isFollowedByParen(statement, dottedMatcher.end(2));
            sites.add(new VisualBasicCallSite(dottedMatcher.group(1), name, parenless, line));
        }

        if (!withStack.isEmpty()) {
            Matcher withMatcher = WITH_RELATIVE_PATTERN.matcher(statement);
            while (withMatcher.find()) {
                String name = withMatcher.group(1);
                if (!isKeyword(name)) {
                    sites.add(new VisualBasicCallSite(".", name, false, line));
                }
            }
        }

        Matcher bareMatcher = BARE_PATTERN.matcher(statement);
        if (bareMatcher.find()) {
            String name = bareMatcher.group(1);
            if (!isKeyword(name)) {
                boolean parenless = !isFollowedByParen(statement, bareMatcher.end(1));
                sites.add(new VisualBasicCallSite(null, name, parenless, line));
            }
        }

        return sites;
    }

    /**
     * Resolves one call site to a target node id, or empty when unresolvable/ambiguous.
     *
     * <p>Stages: {@code New} → the type node; {@code Me}/{@code MyClass} → the enclosing type;
     * {@code MyBase} → the direct supertype; a receiver identifier or a {@code With} expression
     * → the declared type (or the type name); an unqualified name → the enclosing type/supertypes,
     * else the unique project-wide member. For every non-constructor stage the member name is
     * looked up in the target type and its supertype chain: exactly one match wins, otherwise no
     * edge.
     */
    private Optional<String> resolveTarget(VisualBasicCallSite site, VisualBasicMemberScope scope,
                                           Deque<String> withStack) {
        String receiver = site.receiverText();
        String name = site.memberName();

        if ("New".equals(receiver)) {
            return typeResolver.resolveTypeId(name);
        }
        if (receiver == null) {
            return resolveUnqualified(name, scope);
        }

        String targetTypeId;
        if ("Me".equalsIgnoreCase(receiver) || "MyClass".equalsIgnoreCase(receiver)) {
            targetTypeId = scope.enclosingTypeId();
        } else if ("MyBase".equalsIgnoreCase(receiver)) {
            List<String> supers = typeResolver.superTypeIds(scope.enclosingTypeId());
            targetTypeId = supers.isEmpty() ? null : supers.get(0);
        } else if (".".equals(receiver)) {
            String withExpr = withStack.isEmpty() ? null : withStack.peek();
            targetTypeId = withExpr == null ? null : resolveReceiverType(withExpr, scope);
        } else {
            targetTypeId = resolveReceiverType(receiver, scope);
        }

        if (targetTypeId == null) {
            return Optional.empty();
        }
        return lookupMemberInTypeChain(targetTypeId, name);
    }

    /** Stage 2: the declared type of the receiver, else the receiver as a type name. */
    private String resolveReceiverType(String receiver, VisualBasicMemberScope scope) {
        Optional<String> declared = scope.declaredTypeOf(receiver);
        if (declared.isPresent()) {
            String resolved = typeResolver.resolveTypeId(declared.get()).orElse(null);
            if (resolved != null) {
                return resolved;
            }
        }
        return typeResolver.resolveTypeId(receiver).orElse(null);
    }

    /** The member name in the target type and its supertype chain; exactly one match wins. */
    private Optional<String> lookupMemberInTypeChain(String targetTypeId, String name) {
        List<String> typeChain = new ArrayList<>();
        typeChain.add(targetTypeId);
        typeChain.addAll(typeResolver.superTypeIds(targetTypeId));

        List<VisualBasicMemberEntry> matches = new ArrayList<>();
        for (String tid : typeChain) {
            for (VisualBasicMemberEntry entry : index.membersByTypeId().getOrDefault(tid, List.of())) {
                if (entry.member().name().equalsIgnoreCase(name)) {
                    matches.add(entry);
                }
            }
        }
        if (matches.size() == 1) {
            return Optional.of(matches.get(0).nodeId());
        }
        if (matches.size() > 1) {
            log.fine("Ambiguous member " + name + " in " + targetTypeId + " (" + matches.size() + " matches); no edge");
        }
        return Optional.empty();
    }

    /**
     * Stage 4 (unqualified): the enclosing type and its supertypes first, else the unique
     * project-wide member; ambiguous or absent yields no edge.
     */
    private Optional<String> resolveUnqualified(String name, VisualBasicMemberScope scope) {
        String enclosingTypeId = scope.enclosingTypeId();
        List<String> typeChain = new ArrayList<>();
        typeChain.add(enclosingTypeId);
        typeChain.addAll(typeResolver.superTypeIds(enclosingTypeId));

        List<VisualBasicMemberEntry> matches = new ArrayList<>();
        for (String tid : typeChain) {
            for (VisualBasicMemberEntry entry : index.membersByTypeId().getOrDefault(tid, List.of())) {
                if (entry.member().name().equalsIgnoreCase(name)) {
                    matches.add(entry);
                }
            }
        }
        if (matches.size() == 1) {
            return Optional.of(matches.get(0).nodeId());
        }
        if (matches.size() > 1) {
            log.fine("Ambiguous unqualified member " + name + " in " + enclosingTypeId + " (" + matches.size() + " matches); no edge");
            return Optional.empty();
        }

        List<VisualBasicMemberEntry> projectWide =
                index.membersBySimpleName().getOrDefault(name.toLowerCase(Locale.ROOT), List.of());
        if (projectWide.size() == 1) {
            return Optional.of(projectWide.get(0).nodeId());
        }
        return Optional.empty();
    }

    private static boolean isKeyword(String name) {
        return KEYWORDS.contains(name.toLowerCase(Locale.ROOT));
    }

    /** {@code true} when the name at {@code nameEnd} is followed by {@code (} (a parened call). */
    private static boolean isFollowedByParen(String statement, int nameEnd) {
        int i = nameEnd;
        while (i < statement.length() && Character.isWhitespace(statement.charAt(i))) {
            i++;
        }
        return i < statement.length() && statement.charAt(i) == '(';
    }
}
