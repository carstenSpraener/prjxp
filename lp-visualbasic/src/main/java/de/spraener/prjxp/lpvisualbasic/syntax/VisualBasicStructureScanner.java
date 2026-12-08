package de.spraener.prjxp.lpvisualbasic.syntax;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Scans Visual Basic source files into a {@link VisualBasicFileModel}.
 *
 * <p>Detection is line-based on the masked lines (see {@link VisualBasicTokenizer#maskCode}), so
 * string contents and comments can never trigger a structural match; the {@code Attribute VB_Name}
 * value is read from the raw line because it is string content.
 */
public final class VisualBasicStructureScanner {

    private static final Logger log = Logger.getLogger(VisualBasicStructureScanner.class.getName());

    private static final Pattern ATTRIBUTE_NAME_PATTERN = Pattern.compile("^\\s*Attribute\\s+VB_Name\\s*=\\s*\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEADER_PATTERN = Pattern.compile("^\\s*(Imports\\s+.+|Option\\s+.+|Attribute\\s+VB_.+)", Pattern.CASE_INSENSITIVE);
    private static final String VB_IDENTIFIER = "[\\p{L}_][\\p{L}\\p{N}_]*";
    /** A declared type name, optionally namespace-qualified (dots allowed). */
    private static final String VB_TYPE_NAME = "[\\p{L}_][\\p{L}\\p{N}_.]*";
    /** The content of an {@code (Of ...)} argument list, tolerating one/two levels of nested parens. */
    private static final String VB_GENERIC_ARGS =
            "(?:[^()]*|[^()]*\\([^()]*\\)[^()]*|[^()]*\\([^()]*\\)[^()]*\\([^()]*\\)[^()]*\\))";
    /**
     * The full declared type text of a field: an optional {@code New } prefix, the (possibly
     * namespace-qualified) type name, an optional array marker {@code ()} and an optional
     * {@code (Of ...)} generic argument list. Captured whole so the raw text handed to
     * {@code VisualBasicTypeRef} is the complete declared type, not a truncated identifier.
     */
    private static final String VB_TYPE_TEXT =
            "((?:New\\s+)?" + VB_TYPE_NAME + "(?:\\s*\\(\\s*\\))?(?:\\s*\\(\\s*Of\\s+" + VB_GENERIC_ARGS + "\\))?(?:\\?)?)";
    private static final Pattern CONTAINER_PATTERN = Pattern.compile("^\\s*(?:(?:Public|Private|Friend|Partial|NotInheritable|MustInherit|Shared)\\s+)*(Class|Module|Interface|Structure)\\s+(" + VB_IDENTIFIER + ")\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern MEMBER_PATTERN = Pattern.compile("^\\s*(?:(?:Public|Private|Protected|Friend|Static|Shared|Overridable|Overrides|Overloads|MustOverride|Async|Iterator)\\s+)*(Sub|Function|Property(?:\\s+(?:Get|Let|Set))?)\\s+(" + VB_IDENTIFIER + ")\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern END_MEMBER_PATTERN = Pattern.compile("^\\s*End\\s+(Sub|Function|Property)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern END_CONTAINER_PATTERN = Pattern.compile("(?i)^End\\s+(Class|Module|Interface|Structure)\\b.*");
    private static final Pattern DECLARE_PATTERN = Pattern.compile("(?i)^Declare\\b.*");
    private static final Pattern DOC_COMMENT_PATTERN = Pattern.compile("(?i)^Rem\\b.*");
    private static final Pattern FIELD_PATTERN = Pattern.compile("^\\s*(?:(?:Public|Private|Protected|Friend|Static|Shared|Const|Enum|Dim)\\s+)*(" + VB_IDENTIFIER + ")\\s+As\\s+" + VB_TYPE_TEXT, Pattern.CASE_INSENSITIVE);
    private static final Pattern INHERITS_PATTERN = Pattern.compile("^\\s*Inherits\\s+(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern IMPLEMENTS_PATTERN = Pattern.compile("^\\s*Implements\\s+(.+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern RETURN_TYPE_PATTERN = Pattern.compile("\\)\\s*As\\s+(" + VB_IDENTIFIER + "(?:\\s*\\(\\s*\\))?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern BARE_RETURN_TYPE_PATTERN = Pattern.compile("\\bAs\\s+(" + VB_IDENTIFIER + "(?:\\s*\\(\\s*\\))?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PARAM_AS_PATTERN = Pattern.compile("\\bAs\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern PARAM_MODIFIER_PATTERN = Pattern.compile("^(?:ByVal|ByRef|Optional|ParamArray)\\s+", Pattern.CASE_INSENSITIVE);

    /**
     * Reads the file (UTF-8 with a windows-1252 fallback) and scans it.
     */
    public VisualBasicFileModel scan(File f) throws IOException {
        List<String> lines = readAllLines(f);
        return scan(stripExtension(f.getName()), lines);
    }

    /**
     * Scans the given physical lines of a file.
     */
    public VisualBasicFileModel scan(String fileBaseName, List<String> lines) {
        List<String> masked = new ArrayList<>(lines.size());
        for (String line : lines) {
            masked.add(VisualBasicTokenizer.maskCode(line));
        }

        String attributeName = findAttributeName(lines).orElse(null);
        List<Container> containers = findContainers(masked);
        String moduleName = !containers.isEmpty() ? containers.get(0).name
                : attributeName != null ? attributeName : fileBaseName;

        // logical lines (comment/string-free, _-continued lines joined) for signature parsing;
        // container/member detection below stays line-based on the masked lines
        List<String> logical = VisualBasicTokenizer.logicalLines(lines);
        List<VisualBasicMember> allMembers = findMembers(masked, logical);
        int headerToLine = findHeaderToLine(masked);

        List<VisualBasicType> types = new ArrayList<>();
        if (containers.isEmpty()) {
            List<VisualBasicField> fields = findFields(masked, allMembers, 0, lines.size());
            types.add(new VisualBasicType(moduleName, moduleName, VisualBasicTypeKind.IMPLICIT,
                    0, lines.size(), List.of(), List.of(), fields, allMembers));
        } else {
            for (int c = 0; c < containers.size(); c++) {
                Container container = containers.get(c);
                String id = VisualBasicMemberIds.parentId(moduleName, container.name);
                // the primary type carries the whole-file member scan (chunker semantics);
                // further types carry the members inside their own range
                List<VisualBasicMember> members = c == 0 ? allMembers
                        : membersWithin(allMembers, container);
                List<VisualBasicField> fields = findFields(masked, allMembers, container.startLine, container.endLine);
                types.add(new VisualBasicType(container.name, id, typeKindOf(container.kind),
                        container.startLine, container.endLine,
                        findTypeList(masked, container, INHERITS_PATTERN),
                        findTypeList(masked, container, IMPLEMENTS_PATTERN),
                        fields, members));
            }
        }
        return new VisualBasicFileModel(fileBaseName, moduleName, types, lines, headerToLine);
    }

    private List<String> readAllLines(File f) throws IOException {
        List<String> lines;
        try {
            lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
        } catch (MalformedInputException mifXC) {
            log.fine("File " + f.getAbsolutePath() + " is not UTF-8 encoded. Trying windows-1252 fallback.");
            lines = Files.readAllLines(f.toPath(), Charset.forName("windows-1252"));
        }
        // a UTF-8 BOM at the very start of the file would otherwise break the ^\s* anchor on
        // line 1 (Attribute VB_Name / Class would be missed); strip it
        if (!lines.isEmpty() && lines.get(0).startsWith("\uFEFF")) {
            lines.set(0, lines.get(0).substring(1));
        }
        return lines;
    }

    private String stripExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot >= 0 ? fileName.substring(0, dot) : fileName;
    }

    private Optional<String> findAttributeName(List<String> lines) {
        for (String line : lines) {
            Matcher matcher = ATTRIBUTE_NAME_PATTERN.matcher(line);
            if (matcher.find()) {
                return Optional.of(matcher.group(1));
            }
        }
        return Optional.empty();
    }

    private record Container(String name, String kind, int startLine, int endLine) {
    }

    private List<Container> findContainers(List<String> lines) {
        List<Container> containers = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Matcher matcher = CONTAINER_PATTERN.matcher(lines.get(i));
            if (matcher.find()) {
                containers.add(new Container(matcher.group(2), matcher.group(1), i, findContainerEnd(lines, i)));
            }
        }
        return containers;
    }

    private int findContainerEnd(List<String> lines, int startLine) {
        for (int i = startLine + 1; i < lines.size(); i++) {
            if (END_CONTAINER_PATTERN.matcher(lines.get(i).trim()).matches()) {
                return i + 1;
            }
        }
        return lines.size();
    }

    private List<VisualBasicMember> findMembers(List<String> lines, List<String> logical) {
        List<VisualBasicMember> members = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Matcher matcher = MEMBER_PATTERN.matcher(lines.get(i));
            if (matcher.find() && !DECLARE_PATTERN.matcher(lines.get(i).trim()).matches()) {
                String rawKind = matcher.group(1);
                VisualBasicMemberKind kind = memberKindOf(rawKind);
                String endKind = endKindOf(kind);
                int endLine = findMemberEnd(lines, i, endKind);
                int docStartLine = findDocStart(lines, i - 1);
                String name = matcher.group(2);
                // the signature is parsed from the logical line (so a _-continued signature
                // yields its full parameter/return text); the coordinates stay physical
                String signatureLine = logical.get(i);
                if (signatureLine.isEmpty()) {
                    signatureLine = lines.get(i);   // line i continues a previous line; use its own text
                }
                List<VisualBasicParam> params = parseParams(signatureLine);
                String returnTypeName = parseReturnTypeName(signatureLine, kind);
                members.add(new VisualBasicMember(name, name, kind, i, endLine, docStartLine, params, returnTypeName));
                i = endLine - 1;
            }
        }
        return withOverloadIds(members);
    }

    private List<VisualBasicMember> withOverloadIds(List<VisualBasicMember> members) {
        List<String> idNames = VisualBasicMemberIds.idNames(
                members.stream().map(VisualBasicMember::name).toList());
        List<VisualBasicMember> result = new ArrayList<>(members.size());
        for (int i = 0; i < members.size(); i++) {
            VisualBasicMember member = members.get(i);
            result.add(new VisualBasicMember(member.name(), idNames.get(i), member.kind(),
                    member.startLine(), member.endLine(), member.docStartLine(),
                    member.params(), member.returnTypeName()));
        }
        return result;
    }

    private VisualBasicMemberKind memberKindOf(String rawKind) {
        String kind = rawKind.trim().toLowerCase(Locale.ROOT);
        if (kind.equals("sub")) {
            return VisualBasicMemberKind.SUB;
        }
        if (kind.equals("function")) {
            return VisualBasicMemberKind.FUNCTION;
        }
        if (kind.equals("property")) {
            return VisualBasicMemberKind.PROPERTY;
        }
        if (kind.equals("property get")) {
            return VisualBasicMemberKind.PROPERTY_GET;
        }
        if (kind.equals("property let")) {
            return VisualBasicMemberKind.PROPERTY_LET;
        }
        return VisualBasicMemberKind.PROPERTY_SET;
    }

    private String endKindOf(VisualBasicMemberKind kind) {
        return switch (kind) {
            case SUB -> "Sub";
            case FUNCTION -> "Function";
            case PROPERTY, PROPERTY_GET, PROPERTY_LET, PROPERTY_SET -> "Property";
        };
    }

    private int findMemberEnd(List<String> lines, int startLine, String endKind) {
        for (int i = startLine; i < lines.size(); i++) {
            Matcher matcher = END_MEMBER_PATTERN.matcher(lines.get(i));
            if (matcher.find() && matcher.group(1).equalsIgnoreCase(endKind)) {
                return i + 1;
            }
        }
        return Math.min(startLine + 1, lines.size());
    }

    private int findDocStart(List<String> lines, int commentEndLine) {
        int startLine = commentEndLine;
        boolean foundComment = false;
        while (startLine >= 0) {
            String trimmed = lines.get(startLine).trim();
            if (trimmed.startsWith("'") || DOC_COMMENT_PATTERN.matcher(trimmed).matches()) {
                foundComment = true;
                startLine--;
                continue;
            }
            if (trimmed.isEmpty() && foundComment) {
                startLine--;
                continue;
            }
            break;
        }
        return foundComment ? startLine + 1 : -1;
    }

    private int findHeaderToLine(List<String> lines) {
        int toLine = 0;
        for (int i = 0; i < lines.size(); i++) {
            String trimmed = lines.get(i).trim();
            if (trimmed.isEmpty() || HEADER_PATTERN.matcher(lines.get(i)).matches()) {
                toLine = i + 1;
                continue;
            }
            break;
        }
        return toLine;
    }

    private List<VisualBasicField> findFields(List<String> lines, List<VisualBasicMember> members, int fromLine, int toLine) {
        List<VisualBasicField> fields = new ArrayList<>();
        for (int i = fromLine; i < toLine && i < lines.size(); i++) {
            if (isInsideMember(members, i)) {
                continue;
            }
            Matcher matcher = FIELD_PATTERN.matcher(lines.get(i));
            if (matcher.find()) {
                fields.add(new VisualBasicField(matcher.group(1), matcher.group(2), i));
            }
        }
        return fields;
    }

    private boolean isInsideMember(List<VisualBasicMember> members, int line) {
        for (VisualBasicMember member : members) {
            if (line >= member.startLine() && line < member.endLine()) {
                return true;
            }
        }
        return false;
    }

    private List<VisualBasicMember> membersWithin(List<VisualBasicMember> members, Container container) {
        List<VisualBasicMember> result = new ArrayList<>();
        for (VisualBasicMember member : members) {
            if (member.startLine() >= container.startLine && member.startLine() < container.endLine) {
                result.add(member);
            }
        }
        return result;
    }

    private List<String> findTypeList(List<String> lines, Container container, Pattern pattern) {
        for (int i = container.startLine + 1; i < container.endLine && i < lines.size(); i++) {
            Matcher matcher = pattern.matcher(lines.get(i).trim());
            if (matcher.matches()) {
                List<String> types = new ArrayList<>();
                for (String type : matcher.group(1).split(",")) {
                    String trimmed = type.trim();
                    if (!trimmed.isEmpty()) {
                        types.add(trimmed);
                    }
                }
                return types;
            }
        }
        return List.of();
    }

    private VisualBasicTypeKind typeKindOf(String rawKind) {
        return switch (rawKind.toLowerCase(Locale.ROOT)) {
            case "class" -> VisualBasicTypeKind.CLASS;
            case "module" -> VisualBasicTypeKind.MODULE;
            case "interface" -> VisualBasicTypeKind.INTERFACE;
            case "structure" -> VisualBasicTypeKind.STRUCTURE;
            default -> VisualBasicTypeKind.CLASS;
        };
    }

    private List<VisualBasicParam> parseParams(String line) {
        int open = line.indexOf('(');
        if (open < 0) {
            return List.of();
        }
        int close = line.indexOf(')', open);
        if (close < 0) {
            return List.of();
        }
        String inside = line.substring(open + 1, close).trim();
        if (inside.isEmpty()) {
            return List.of();
        }
        List<VisualBasicParam> params = new ArrayList<>();
        for (String part : inside.split(",")) {
            String param = part.trim();
            if (param.isEmpty()) {
                continue;
            }
            param = PARAM_MODIFIER_PATTERN.matcher(param).replaceFirst("");
            Matcher asMatcher = PARAM_AS_PATTERN.matcher(param);
            if (asMatcher.find()) {
                int at = asMatcher.start();
                params.add(new VisualBasicParam(param.substring(0, at).trim(), param.substring(at + 2).trim()));
            } else {
                params.add(new VisualBasicParam(param, null));
            }
        }
        return params;
    }

    private String parseReturnTypeName(String line, VisualBasicMemberKind kind) {
        if (kind == VisualBasicMemberKind.SUB || kind == VisualBasicMemberKind.PROPERTY_LET || kind == VisualBasicMemberKind.PROPERTY_SET) {
            return null;
        }
        Pattern pattern = line.contains(")") ? RETURN_TYPE_PATTERN : BARE_RETURN_TYPE_PATTERN;
        Matcher matcher = pattern.matcher(line);
        return matcher.find() ? matcher.group(1) : null;
    }
}
