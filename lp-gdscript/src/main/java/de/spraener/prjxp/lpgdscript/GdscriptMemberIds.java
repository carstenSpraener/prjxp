package de.spraener.prjxp.lpgdscript;

/**
 * Builds the ID text shared by the GDScript chunker and the code-graph builder.
 *
 * <p>Chunk ids and graph node ids must be byte-identical so the host can stamp the
 * {@code graph_node} metadata on chunks directly from the graph builder. These helpers are
 * therefore the single source of truth for the GDScript id text (e.g. {@code Player.move(dir)}),
 * shared by {@link GdscriptCodeChunker} and {@link GdscriptCodeGraphBuilder}.
 */
final class GdscriptMemberIds {

    private GdscriptMemberIds() {
    }

    /** The logical base id: the {@code class_name} if present, else the file base name. */
    static String baseId(String className, String fileBaseName) {
        return (className == null || className.isBlank()) ? fileBaseName : className;
    }

    /**
     * Rebases a basename-based base id onto the project-relative path (mirrors the host's
     * {@code rebaseIdToProjectPath}). A {@code class_name}-based id is returned unchanged.
     * Used by the builder, which knows the project root; the chunker uses {@link #baseId} directly.
     */
    static String rebaseBaseId(String baseId, String fileBaseName, String projectRelPath) {
        if (baseId == null || projectRelPath == null || projectRelPath.isBlank()) {
            return baseId;
        }
        return baseId.equals(fileBaseName) ? projectRelPath : baseId;
    }

    /** A type node id (identical to the base id). */
    static String typeId(String baseId) {
        return baseId;
    }

    /** A method node id: {@code baseId.name(paramText)}. */
    static String funcId(String baseId, String name, String paramText) {
        return baseId + "." + name + "(" + paramText + ")";
    }

    /**
     * The normalized parameter text of a {@code func} signature: the text between the first
     * {@code (} after the {@code func} keyword and its matching {@code )}, with all whitespace
     * runs collapsed to a single space and trimmed. Returns {@code ""} when the signature has no
     * balanced paren pair. Multi-line signatures are accepted (the input is the joined signature text).
     */
    static String paramText(String signatureText) {
        if (signatureText == null) {
            return "";
        }
        int funcIdx = signatureText.indexOf("func");
        if (funcIdx < 0) {
            return "";
        }
        int openIdx = signatureText.indexOf('(', funcIdx);
        if (openIdx < 0) {
            return "";
        }
        int depth = 0;
        int closeIdx = -1;
        for (int i = openIdx; i < signatureText.length(); i++) {
            char c = signatureText.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    closeIdx = i;
                    break;
                }
            }
        }
        if (closeIdx < 0) {
            return "";
        }
        return signatureText.substring(openIdx + 1, closeIdx).replaceAll("\\s+", " ").trim();
    }
}
