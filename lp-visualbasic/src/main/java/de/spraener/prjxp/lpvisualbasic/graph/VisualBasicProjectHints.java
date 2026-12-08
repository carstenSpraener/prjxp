package de.spraener.prjxp.lpvisualbasic.graph;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Advisory, project-file-independent hints read from an optional {@code *.vbproj} file.
 *
 * <p>The hints are <em>advisory only</em>: they are consumed from Phase 03 for type resolution.
 * Node ids never depend on them, and a missing or malformed project file is not an error —
 * {@link #empty()} is returned instead.
 *
 * @param rootNamespace the {@code <RootNamespace>} value, or {@code null} when absent
 * @param declaredFiles the {@code <Compile Include="..."/>} file names in document order
 */
public record VisualBasicProjectHints(String rootNamespace, List<String> declaredFiles) {

    private static final Pattern ROOT_NAMESPACE_PATTERN =
            Pattern.compile("<RootNamespace>\\s*([^<]*?)\\s*</RootNamespace>", Pattern.CASE_INSENSITIVE);
    private static final Pattern COMPILE_INCLUDE_PATTERN =
            Pattern.compile("<Compile\\s+Include\\s*=\\s*\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);

    /** Hints for a project without a readable {@code .vbproj} file. */
    public static VisualBasicProjectHints empty() {
        return new VisualBasicProjectHints(null, List.of());
    }

    /**
     * Parses the given {@code .vbproj} file. Any failure (missing file, unreadable content,
     * nothing recognizable) yields {@link #empty()} — this never throws.
     */
    public static VisualBasicProjectHints parse(Path projectFile) {
        try {
            String content = Files.readString(projectFile);
            String rootNamespace = null;
            Matcher namespaceMatcher = ROOT_NAMESPACE_PATTERN.matcher(content);
            if (namespaceMatcher.find()) {
                rootNamespace = namespaceMatcher.group(1);
            }
            List<String> declaredFiles = new ArrayList<>();
            Matcher includeMatcher = COMPILE_INCLUDE_PATTERN.matcher(content);
            while (includeMatcher.find()) {
                declaredFiles.add(includeMatcher.group(1));
            }
            if (rootNamespace == null && declaredFiles.isEmpty()) {
                return empty();
            }
            return new VisualBasicProjectHints(rootNamespace, List.copyOf(declaredFiles));
        } catch (Exception e) {
            return empty();
        }
    }
}
