package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicFileModel;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicMember;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicParam;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicTokenizer;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The per-member type environment of a Visual Basic member: the enclosing type id plus a map of
 * variable name (lowercase) to declared type text.
 *
 * <p>Variables are collected in precedence order (later wins for the same name):
 * <ol>
 *   <li>fields of the enclosing type and its resolvable supertypes;</li>
 *   <li>parameters;</li>
 *   <li>{@code Dim}/{@code Static} locals;</li>
 *   <li>{@code For} loop variables.</li>
 * </ol>
 *
 * <p>Multi-declarations ({@code Dim a, b As Integer}) are skipped entirely: VB would type only
 * the last variable, and guessing the others risks a wrong edge.
 */
public final class VisualBasicMemberScope {

    /** A type name optionally followed by a parenthesised part ({@code (Of ...)} or {@code ()}). */
    private static final String TYPE_TEXT = "[A-Za-z_][\\w.]*" + "(?:\\s*\\([^)]*\\))?";

    private static final Pattern DIM_AS_PATTERN = Pattern.compile(
            "^\\s*(?:Dim|Static)\\s+([A-Za-z_]\\w*)\\s+As\\s+(?:New\\s+)?(" + TYPE_TEXT + ")",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DIM_EQ_NEW_PATTERN = Pattern.compile(
            "^\\s*Dim\\s+([A-Za-z_]\\w*)\\s*=\\s*New\\s+(" + TYPE_TEXT + ")",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern FOR_AS_PATTERN = Pattern.compile(
            "^\\s*For(?:\\s+Each)?\\s+([A-Za-z_]\\w*)\\s+As\\s+(" + TYPE_TEXT + ")",
            Pattern.CASE_INSENSITIVE);

    private final String enclosingTypeId;
    private final Map<String, String> variableTypes;

    private VisualBasicMemberScope(String enclosingTypeId, Map<String, String> variableTypes) {
        this.enclosingTypeId = enclosingTypeId;
        this.variableTypes = variableTypes;
    }

    /**
     * Builds the scope of the given member.
     *
     * @param model  the file the member was declared in (for the body lines)
     * @param type   the enclosing type (merged for partial classes)
     * @param member the member
     * @param index  the symbol index (for fields and supertypes)
     */
    public static VisualBasicMemberScope of(VisualBasicFileModel model, VisualBasicType type,
                                            VisualBasicMember member, VisualBasicSymbolIndex index) {
        return of(model, type, member, index, VisualBasicTokenizer.logicalLines(model.lines()));
    }

    /**
     * Builds the scope of the given member from precomputed logical lines, so a caller that
     * resolves several members of one file does not re-tokenize the file per member.
     */
    public static VisualBasicMemberScope of(VisualBasicFileModel model, VisualBasicType type,
                                            VisualBasicMember member, VisualBasicSymbolIndex index,
                                            List<String> logicalLines) {
        Map<String, String> variableTypes = new LinkedHashMap<>();
        String typeId = type.id();

        // 1. fields of the enclosing type and its resolvable supertypes
        VisualBasicTypeResolver typeResolver = new VisualBasicTypeResolver(index);
        List<String> typeChain = new ArrayList<>();
        typeChain.add(typeId);
        typeChain.addAll(typeResolver.superTypeIds(typeId));
        for (String tid : typeChain) {
            Map<String, String> fields = index.fieldsByTypeId().get(tid);
            if (fields != null) {
                variableTypes.putAll(fields);
            }
        }

        // 2. parameters
        for (VisualBasicParam param : member.params()) {
            if (param.typeName() != null) {
                variableTypes.put(param.name().toLowerCase(Locale.ROOT), param.typeName());
            }
        }

        // 3. locals, 4. For loop variables (from the body, signature line skipped)
        List<String> bodyStatements = new ArrayList<>();
        for (int line = member.startLine() + 1; line < member.endLine() && line < logicalLines.size(); line++) {
            String logical = logicalLines.get(line);
            if (logical.isEmpty()) {
                continue;   // a continuation of the previous physical line
            }
            bodyStatements.addAll(VisualBasicTokenizer.statements(logical));
        }
        addLocals(bodyStatements, variableTypes);

        return new VisualBasicMemberScope(typeId, variableTypes);
    }

    /** The id of the enclosing type. */
    public String enclosingTypeId() {
        return enclosingTypeId;
    }

    /**
     * The declared type text of the given variable name (case-insensitive), or empty when the
     * name is not a known variable (field, parameter, local or loop variable).
     */
    public Optional<String> declaredTypeOf(String variableName) {
        return Optional.ofNullable(variableTypes.get(variableName.toLowerCase(Locale.ROOT)));
    }

    /** Adds the body's local variables; {@code For} variables win over {@code Dim} locals. */
    private static void addLocals(List<String> statements, Map<String, String> variableTypes) {
        for (String statement : statements) {
            addDimLocal(statement, variableTypes);
        }
        for (String statement : statements) {
            addForVariable(statement, variableTypes);
        }
    }

    private static void addDimLocal(String statement, Map<String, String> variableTypes) {
        Matcher matcher = DIM_AS_PATTERN.matcher(statement);
        if (matcher.find()) {
            if (!isMultiDeclaration(statement)) {
                variableTypes.put(matcher.group(1).toLowerCase(Locale.ROOT), matcher.group(2));
            }
            return;
        }
        matcher = DIM_EQ_NEW_PATTERN.matcher(statement);
        if (matcher.find()) {
            variableTypes.put(matcher.group(1).toLowerCase(Locale.ROOT), matcher.group(2));
        }
    }

    private static void addForVariable(String statement, Map<String, String> variableTypes) {
        Matcher matcher = FOR_AS_PATTERN.matcher(statement);
        if (matcher.find()) {
            variableTypes.put(matcher.group(1).toLowerCase(Locale.ROOT), matcher.group(2));
        }
    }

    /**
     * {@code true} when a {@code Dim}/{@code Static} statement declares more than one variable:
     * a top-level comma before the first {@code =} (the variable list).
     */
    private static boolean isMultiDeclaration(String statement) {
        int depth = 0;
        for (int i = 0; i < statement.length(); i++) {
            char c = statement.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (depth == 0) {
                if (c == ',') {
                    return true;
                }
                if (c == '=') {
                    return false;   // reached the initializer; no comma in the variable list
                }
            }
        }
        return false;
    }
}
