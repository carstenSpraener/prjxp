package de.spraener.prjxp.lptypescript.syntax;

import de.spraener.prjxp.common.util.ValueContainer;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure structural scanner for TypeScript source lines.
 * <p>
 * Detects types (classes/interfaces, nested ones included; enums and type aliases from
 * Phase 03 on), their method-like members (with parsed parameters, return types and
 * modifiers from Phase 03 on), their fields, top-level functions (nested ones included)
 * and the import range, and assembles them into a {@link TypeScriptFileModel}. The scan is
 * pure: no I/O, no exceptions — file reading stays with the caller.
 * <p>
 * The patterns and the brace/JSDoc bookkeeping are the line-based heuristics the chunker has
 * always used; they are deliberately not a tokenizer (comment/string masking arrives in
 * Phase 04, for call-site extraction only).
 * <p>
 * Phase 03 additions are strictly additive: the ids, line ranges and member lists the
 * chunker consumes are unchanged (the chunker skips the new kinds
 * {@link TypeScriptTypeKind#ENUM}/{@link TypeScriptTypeKind#TYPE_ALIAS} and
 * {@link TypeScriptMemberKind#INTERFACE_SIGNATURE}).
 */
public final class TypeScriptStructureScanner {

    private static final Pattern IMPORT_PATTERN = Pattern.compile("^\\s*import\\s+.*from\\s+['\"].*['\"];?\\s*$");
    private static final Pattern CLASS_PATTERN = Pattern.compile("^\\s*(export\\s+)?(default\\s+)?(abstract\\s+)?(class|interface)\\s+(\\w+)");
    private static final Pattern METHOD_PATTERN = Pattern.compile("^\\s*(public|private|protected)?\\s*(async\\s+)?(\\w+)\\s*\\(.*\\)\\s*(:\\s*\\S+)?\\s*\\{");
    private static final Pattern FUNCTION_PATTERN = Pattern.compile("^\\s*(export\\s+)?(async\\s+)?function\\s+(\\w+)\\s*\\(.*\\)");
    private static final Pattern ENUM_PATTERN = Pattern.compile("^\\s*(?:export\\s+)?(?:const\\s+)?enum\\s+(\\w+)");
    private static final Pattern TYPE_ALIAS_PATTERN = Pattern.compile("^\\s*(?:export\\s+)?type\\s+(\\w+)\\s*(?:<[^>]*>)?\\s*=");
    private static final Pattern FIELD_PATTERN = Pattern.compile(
            "^\\s*(?:(?:public|private|protected|readonly|static|declare|override|abstract|accessor)\\s+)*([#\\w$]+)\\s*[?!]?\\s*(?::\\s*(.+?))?\\s*(?:=[^;]*)?;?\\s*$");
    private static final Pattern INTERFACE_SIGNATURE_PATTERN = Pattern.compile(
            "^\\s*(?:readonly\\s+)?([\\w$]+)\\s*\\??\\s*\\((.*)\\)\\s*:\\s*(.+?)\\s*;?$");
    private static final Pattern STATIC_PATTERN = Pattern.compile("(?<![\\w$])static(?![\\w$])");
    private static final Pattern MODIFIER_PATTERN = Pattern.compile("^(?:public|private|protected|readonly|static)\\s+");
    private static final Pattern EXTENDS_PATTERN = Pattern.compile("(?<![\\w$])extends(?![\\w$])");
    private static final Pattern IMPLEMENTS_PATTERN = Pattern.compile("(?<![\\w$])implements(?![\\w$])");

    /**
     * {@link #METHOD_PATTERN} also matches brace blocks that start like a call, most notably
     * {@code if (...)}. Such control-flow blocks are not methods; without this guard every
     * {@code if} block in a class produced a chunk with the same id ({@code Class.if}) and the
     * lucene store rejected the project as a duplicate semantic node.
     */
    private static final Set<String> CONTROL_FLOW_KEYWORDS = Set.of(
            "if", "else", "for", "while", "do", "switch", "case", "catch", "finally",
            "try", "throw", "return", "new");

    /**
     * Pure scan over already-read lines; no I/O, no exceptions.
     *
     * @param moduleName   the module name (file base name without ".ts")
     * @param fileBaseName the file name as on disk
     * @param lines        the file's lines, 0-based
     */
    public TypeScriptFileModel scan(String moduleName, String fileBaseName, List<String> rawLines) {
        // BOM normalisation (Phase 06): a leading \uFEFF on line 0 would prevent every
        // pattern from matching. We strip it in this single shared place so that the chunker
        // and the graph builder (both consuming the model's lines) react identically.
        // The model carries the normalised list; the chunker uses model.lines() for content.
        final List<String> lines = stripBom(rawLines);

        // Import range
        final ValueContainer<Integer> vcFromLine = new ValueContainer<>(Integer.MAX_VALUE);
        final ValueContainer<Integer> vcToLine = new ValueContainer<>(0);

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (IMPORT_PATTERN.matcher(line).matches()) {
                if (i < vcFromLine.getValue()) {
                    vcFromLine.setValue(i);
                }
                if (i >= vcToLine.getValue()) {
                    vcToLine.setValue(i + 1);
                }
            }
        }

        int importsFromLine = vcFromLine.getValue() == Integer.MAX_VALUE ? -1 : vcFromLine.getValue();
        int importsToLine = vcFromLine.getValue() == Integer.MAX_VALUE ? 0 : vcToLine.getValue();

        // Parsed imports (Phase 03): every line that parses as an import statement; the
        // relFile component is null — the scanner does not know the project-relative path,
        // the graph builder re-attaches it.
        List<TypeScriptImport> imports = new ArrayList<>();
        for (String line : lines) {
            TypeScriptImport parsed = TypeScriptImports.parse(null, line);
            if (parsed != null) {
                imports.add(parsed);
            }
        }

        // Types: every class/interface declaration in file order (nested classes included),
        // plus enums and type aliases (Phase 03, graph-only kinds)
        List<TypeScriptType> types = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            Matcher classMatcher = CLASS_PATTERN.matcher(line);
            if (classMatcher.find()) {
                String typeName = classMatcher.group(5);
                TypeScriptTypeKind kind = "interface".equals(classMatcher.group(4))
                        ? TypeScriptTypeKind.INTERFACE
                        : TypeScriptTypeKind.CLASS;
                int typeEndLine = findClassEndLine(lines, i);
                String typeId = TypeScriptMemberIds.typeId(moduleName, typeName);

                List<String> extendsTypes = List.of();
                List<String> implementsTypes = List.of();
                if (kind == TypeScriptTypeKind.CLASS || kind == TypeScriptTypeKind.INTERFACE) {
                    Header header = parseHeader(lines, i, classMatcher.end(5), kind);
                    extendsTypes = header.extendsTypes();
                    implementsTypes = header.implementsTypes();
                }

                List<TypeScriptMember> members = new ArrayList<>();
                for (int j = i + 1; j < typeEndLine; j++) {
                    String memberLine = lines.get(j);
                    if (METHOD_PATTERN.matcher(memberLine).matches()) {
                        String memberName = extractMethodName(memberLine);
                        if (CONTROL_FLOW_KEYWORDS.contains(memberName)) {
                            continue;   // `if (...) {` is control flow, not a method
                        }
                        int memberEndLine = findMethodEndLine(lines, j);
                        int docStartLine = j > 0 && lines.get(j - 1).trim().startsWith("*")
                                ? findJsDocStart(lines, j - 1)
                                : -1;
                        TypeScriptMemberKind memberKind = "constructor".equals(memberName)
                                ? TypeScriptMemberKind.CONSTRUCTOR
                                : TypeScriptMemberKind.METHOD;
                        members.add(new TypeScriptMember(
                                memberName,
                                TypeScriptMemberIds.memberId(typeId, memberName),
                                memberKind,
                                j, memberEndLine, docStartLine,
                                extractParams(memberLine),
                                extractReturnTypeName(memberLine),
                                isStatic(memberLine)));
                    } else if (kind == TypeScriptTypeKind.INTERFACE) {
                        Matcher signature = INTERFACE_SIGNATURE_PATTERN.matcher(memberLine);
                        if (signature.matches()) {
                            String memberName = signature.group(1);
                            if (!CONTROL_FLOW_KEYWORDS.contains(memberName)) {
                                int docStartLine = j > 0 && lines.get(j - 1).trim().startsWith("*")
                                        ? findJsDocStart(lines, j - 1)
                                        : -1;
                                members.add(new TypeScriptMember(
                                        memberName,
                                        TypeScriptMemberIds.memberId(typeId, memberName),
                                        TypeScriptMemberKind.INTERFACE_SIGNATURE,
                                        j, j + 1, docStartLine,
                                        extractParams(memberLine),
                                        extractReturnTypeName(memberLine),
                                        false));
                            }
                        }
                    }
                }

                List<TypeScriptField> fields = new ArrayList<>(extractFields(lines, i, typeEndLine, members));
                // Phase 06: constructor param-properties (private/public/protected/readonly)
                // become fields for type resolution (FIELD edges in the graph).
                for (TypeScriptMember member : members) {
                    if (member.kind() == TypeScriptMemberKind.CONSTRUCTOR) {
                        for (TypeScriptParam param : member.params()) {
                            if (param.hasModifier() && param.typeName() != null) {
                                fields.add(new TypeScriptField(param.name(), param.typeName()));
                            }
                        }
                    }
                }
                types.add(new TypeScriptType(typeName, typeId, kind, i, typeEndLine,
                        extendsTypes, implementsTypes, List.copyOf(fields), members));
            } else {
                Matcher enumMatcher = ENUM_PATTERN.matcher(line);
                if (enumMatcher.find()) {
                    String typeName = enumMatcher.group(1);
                    types.add(new TypeScriptType(typeName,
                            TypeScriptMemberIds.typeId(moduleName, typeName),
                            TypeScriptTypeKind.ENUM, i, findClassEndLine(lines, i),
                            List.of(), List.of(), List.of(), List.of()));
                } else {
                    Matcher aliasMatcher = TYPE_ALIAS_PATTERN.matcher(line);
                    if (aliasMatcher.find()) {
                        String typeName = aliasMatcher.group(1);
                        types.add(new TypeScriptType(typeName,
                                TypeScriptMemberIds.typeId(moduleName, typeName),
                                TypeScriptTypeKind.TYPE_ALIAS, i, i + 1,
                                List.of(), List.of(), List.of(), List.of()));
                    }
                }
            }
        }

        // Functions: every line matching the function pattern in file order,
        // including functions nested inside other functions or methods
        List<TypeScriptFunction> functions = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (FUNCTION_PATTERN.matcher(line).matches()) {
                String functionName = extractFunctionName(line);
                int functionEndLine = findMethodEndLine(lines, i);
                int docStartLine = i > 0 && lines.get(i - 1).trim().startsWith("*")
                        ? findJsDocStart(lines, i - 1)
                        : -1;
                functions.add(new TypeScriptFunction(
                        functionName,
                        TypeScriptMemberIds.functionId(moduleName, functionName),
                        i, functionEndLine, docStartLine));
            }
        }

        return new TypeScriptFileModel(fileBaseName, moduleName, lines, importsFromLine, importsToLine,
                types, functions, imports);
    }

    /**
     * Strips a leading BOM ({@code \uFEFF}) from line 0, returning a new list.
     * The input list is not mutated.
     */
    private static List<String> stripBom(List<String> lines) {
        if (lines.isEmpty() || !lines.get(0).startsWith("\uFEFF")) {
            return lines;
        }
        List<String> copy = new ArrayList<>(lines);
        copy.set(0, copy.get(0).substring(1));
        return copy;
    }

    /** Whether the line looks like a method declaration (signature with an opening brace). */
    public boolean isMethodLine(String line) {
        return METHOD_PATTERN.matcher(line).matches();
    }

    /** Whether the name is a control-flow keyword rather than a method name. */
    public boolean isControlFlowKeyword(String name) {
        return CONTROL_FLOW_KEYWORDS.contains(name);
    }

    /** Exclusive end line of the class declared at {@code classStartLine}; the file end when unbalanced. */
    public int findClassEndLine(List<String> codeLines, int classStartLine) {
        int braceCount = 0;
        boolean foundOpening = false;

        for (int i = classStartLine; i < codeLines.size(); i++) {
            String line = codeLines.get(i);
            for (char c : line.toCharArray()) {
                if (c == '{') {
                    braceCount++;
                    foundOpening = true;
                } else if (c == '}') {
                    braceCount--;
                    if (foundOpening && braceCount == 0) {
                        return i + 1;
                    }
                }
            }
        }

        return codeLines.size();
    }

    /** Exclusive end line of the method declared at {@code methodStartLine}; the file end when unbalanced. */
    public int findMethodEndLine(List<String> codeLines, int methodStartLine) {
        int braceCount = 0;
        boolean foundOpening = false;

        for (int i = methodStartLine; i < codeLines.size(); i++) {
            String line = codeLines.get(i);
            for (char c : line.toCharArray()) {
                if (c == '{') {
                    braceCount++;
                    foundOpening = true;
                } else if (c == '}') {
                    braceCount--;
                    if (foundOpening && braceCount == 0) {
                        return i + 1;
                    }
                }
            }
        }

        return codeLines.size();
    }

    /** 0-based start of the JSDoc block whose last line is {@code commentEndLine}. */
    public int findJsDocStart(List<String> codeLines, int commentEndLine) {
        int startLine = commentEndLine;
        while (startLine >= 0 && (codeLines.get(startLine).trim().startsWith("*") ||
                codeLines.get(startLine).trim().startsWith("/*"))) {
            startLine--;
        }
        return startLine + 1;
    }

    /** The method name of a matching line (group 3); "unknown" when the pattern does not match. */
    public String extractMethodName(String line) {
        Matcher matcher = METHOD_PATTERN.matcher(line);
        if (matcher.find()) {
            return matcher.group(3);
        }
        return "unknown";
    }

    /** The function name of a matching line (group 3); "unknown" when the pattern does not match. */
    public String extractFunctionName(String line) {
        Matcher matcher = FUNCTION_PATTERN.matcher(line);
        if (matcher.find()) {
            return matcher.group(3);
        }
        return "unknown";
    }

    /**
     * The {@code extends}/{@code implements} entries of a class/interface header.
     * Phase 06: multi-line headers are supported — the lines from the declaration to the
     * first line containing {@code {} (max 5 lines) are joined for edge parsing only;
     * {@code startLine}/{@code endLine} and the chunk content are unchanged.
     * Generics in the name are cut off. For classes the {@code extends} list is reduced to
     * its first entry (TypeScript allows exactly one superclass); interfaces have no
     * {@code implements}.
     */
    private record Header(List<String> extendsTypes, List<String> implementsTypes) {
    }

    private static final int MAX_HEADER_LINES = 5;

    private static Header parseHeader(List<String> lines, int startLine, int nameEnd, TypeScriptTypeKind kind) {
        // Join up to MAX_HEADER_LINES lines (or until a line with '{') for the header text.
        // Only the edge parsing uses this join; startLine/endLine/chunk content are unchanged.
        StringBuilder headerText = new StringBuilder();
        for (int i = startLine; i < Math.min(startLine + MAX_HEADER_LINES, lines.size()); i++) {
            String line = lines.get(i);
            headerText.append(line).append(' ');
            if (line.contains("{")) {
                break;
            }
        }
        String joined = headerText.toString();
        // Re-derive the "rest" after the type name from the joined text.
        // The name ends at nameEnd in the first line; in the joined text the name is at the
        // same position (the first line is unchanged), so we can use the same offset.
        String rest = joined.substring(nameEnd);
        if (rest.startsWith("<")) {
            int depth = 0;
            for (int i = 0; i < rest.length(); i++) {
                char c = rest.charAt(i);
                if (c == '<') {
                    depth++;
                } else if (c == '>') {
                    depth--;
                    if (depth == 0) {
                        rest = rest.substring(i + 1);
                        break;
                    }
                }
            }
        }
        rest = rest.trim();

        int extIdx = keywordIndex(rest, EXTENDS_PATTERN);
        int implIdx = keywordIndex(rest, IMPLEMENTS_PATTERN);
        int braceIdx = rest.indexOf('{');

        List<String> extendsList = List.of();
        List<String> implementsList = List.of();
        if (extIdx >= 0) {
            int from = extIdx + "extends".length();
            int to = implIdx > extIdx ? implIdx : (braceIdx >= 0 ? braceIdx : rest.length());
            extendsList = splitTypeList(rest.substring(from, to));
        }
        if (implIdx >= 0) {
            int from = implIdx + "implements".length();
            int to = braceIdx >= 0 ? braceIdx : rest.length();
            implementsList = splitTypeList(rest.substring(from, to));
        }

        if (kind == TypeScriptTypeKind.CLASS) {
            extendsList = extendsList.isEmpty() ? List.of() : List.of(extendsList.get(0));
        } else {
            implementsList = List.of();   // interfaces have no implements clause
        }
        return new Header(extendsList, implementsList);
    }

    /** The index of the first whole-word keyword match in {@code text}, or {@code -1}. */
    private static int keywordIndex(String text, Pattern pattern) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.start() : -1;
    }

    /** Splits a clause on top-level commas; nested brackets stay together. */
    private static List<String> splitTypeList(String text) {
        List<String> result = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '<' || c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == '>' || c == ')' || c == ']' || c == '}') {
                // Phase 06: the > of an arrow (=>) is not a closing bracket
                if (c == '>' && i > 0 && text.charAt(i - 1) == '=') {
                    continue;
                }
                depth--;
            } else if (c == ',' && depth == 0) {
                String part = text.substring(start, i).trim();
                if (!part.isEmpty()) {
                    result.add(part);
                }
                start = i + 1;
            }
        }
        String last = text.substring(start).trim();
        if (!last.isEmpty()) {
            result.add(last);
        }
        return result;
    }

    /**
     * The fields of the type: lines inside {@code [typeStartLine + 1, typeEndLine)} that are
     * not inside any member range and carry an explicit type annotation. Lines without an
     * annotation are not fields (no {@code any} guessing).
     */
    private static List<TypeScriptField> extractFields(List<String> lines, int typeStartLine,
                                                      int typeEndLine, List<TypeScriptMember> members) {
        List<TypeScriptField> fields = new ArrayList<>();
        for (int j = typeStartLine + 1; j < typeEndLine && j < lines.size(); j++) {
            if (inMemberRange(j, members)) {
                continue;
            }
            Matcher matcher = FIELD_PATTERN.matcher(lines.get(j));
            if (matcher.matches()) {
                String typeName = matcher.group(2);
                if (typeName != null && !typeName.trim().isEmpty()) {
                    fields.add(new TypeScriptField(matcher.group(1), typeName.trim()));
                }
            }
        }
        return fields;
    }

    /** Whether the line is inside any member's {@code [startLine, endLine)} range. */
    private static boolean inMemberRange(int line, List<TypeScriptMember> members) {
        for (TypeScriptMember member : members) {
            if (line >= member.startLine() && line < member.endLine()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The parameters of a signature line: the text between the first {@code (} and its
     * matching {@code (}), split on top-level commas. {@code ...name} is rest, {@code name?}
     * is optional, a default ({@code = ...}) is cut off, leading modifiers are stripped; a
     * parameter without {@code :} has a {@code null} type.
     */
    public List<TypeScriptParam> extractParams(String line) {
        List<TypeScriptParam> params = new ArrayList<>();
        int open = line.indexOf('(');
        if (open < 0) {
            return params;
        }
        int close = matchingCloseParen(line, open);
        if (close < 0) {
            return params;
        }
        for (String part : splitTypeList(line.substring(open + 1, close))) {
            TypeScriptParam param = parseParam(part);
            if (param != null) {
                params.add(param);
            }
        }
        return params;
    }

    /** Parses one parameter part; {@code null} for empty parts. */
    private static TypeScriptParam parseParam(String raw) {
        String text = raw.trim();
        if (text.isEmpty()) {
            return null;
        }
        boolean rest = false;
        if (text.startsWith("...")) {
            rest = true;
            text = text.substring(3).trim();
        }
        boolean hasModifier = false;
        Matcher modifier = MODIFIER_PATTERN.matcher(text);
        while (modifier.find()) {
            hasModifier = true;
            text = text.substring(modifier.end()).trim();
            modifier = MODIFIER_PATTERN.matcher(text);
        }
        int colon = topLevelIndex(text, ':');
        String name;
        String typeName = null;
        if (colon >= 0) {
            name = text.substring(0, colon).trim();
            String typeText = text.substring(colon + 1).trim();
            int equals = topLevelIndex(typeText, '=');
            if (equals >= 0) {
                typeText = typeText.substring(0, equals).trim();
            }
            typeName = typeText.isEmpty() ? null : typeText;
        } else {
            name = text;
        }
        boolean optional = name.endsWith("?");
        if (optional) {
            name = name.substring(0, name.length() - 1).trim();
        }
        if (name.isEmpty()) {
            return null;
        }
        return new TypeScriptParam(name, typeName, optional, rest, hasModifier);
    }

    /**
     * The return type of a signature line: the text after the last {@code )} before the
     * first {@code {} (or end of line), after a leading {@code :}, cut at {@code {} or
     * {@code ;}; {@code null} when there is none.
     */
    public String extractReturnTypeName(String line) {
        int brace = line.indexOf('{');
        int limit = brace >= 0 ? brace : line.length();
        int lastParen = -1;
        for (int i = 0; i < limit; i++) {
            if (line.charAt(i) == ')') {
                lastParen = i;
            }
        }
        if (lastParen < 0) {
            return null;
        }
        String rest = line.substring(lastParen + 1);
        int cut = rest.length();
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c == '{' || c == ';') {
                cut = i;
                break;
            }
        }
        String type = rest.substring(0, cut).trim();
        if (type.startsWith(":")) {
            type = type.substring(1).trim();
        }
        return type.isEmpty() ? null : type;
    }

    /** Whether the signature line carries a {@code static} modifier before the name. */
    private static boolean isStatic(String line) {
        int open = line.indexOf('(');
        String prefix = open >= 0 ? line.substring(0, open) : line;
        return STATIC_PATTERN.matcher(prefix).find();
    }

    /** The index of the {@code (} at {@code open} that closes it, or {@code -1} when unbalanced. */
    private static int matchingCloseParen(String line, int open) {
        int depth = 0;
        for (int i = open; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** The index of the first {@code target} at bracket depth 0, or {@code -1}. */
    private static int topLevelIndex(String text, char target) {
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '<' || c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == '>' || c == ')' || c == ']' || c == '}') {
                depth--;
            } else if (c == target && depth == 0) {
                if (target == '=' && i + 1 < text.length() && text.charAt(i + 1) == '>') {
                    continue;   // => is not a default value
                }
                return i;
            }
        }
        return -1;
    }
}
