package de.spraener.prjxp.lpcsharp;

import de.spraener.prjxp.lpcsharp.grammar.CSharpParser;
import org.antlr.v4.runtime.tree.TerminalNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds the textual parameter lists used in chunk ids and code-graph node ids.
 *
 * <p>Chunk ids and graph node ids must be byte-identical so the host can stamp the
 * {@code graph_node} metadata on chunks directly from the graph builder. These
 * helpers are therefore the single source of truth for the parameter-id text
 * (e.g. {@code Add(int a, int b)}), shared by {@link CSharpCodeChunker} and
 * {@link CSharpCodeGraphBuilder}.
 */
final class CSharpMemberIds {

    private CSharpMemberIds() {
    }

    static String paramListText(CSharpParser.Parameter_listContext pl) {
        if (pl == null) {
            return "";
        }
        return paramListText(pl.parameter());
    }

    static String paramListText(CSharpParser.Bracketed_parameter_listContext bpl) {
        if (bpl == null) {
            return "";
        }
        return paramListText(bpl.parameter());
    }

    static String paramListText(List<CSharpParser.ParameterContext> params) {
        if (params.isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        for (CSharpParser.ParameterContext p : params) {
            parts.add(paramText(p));
        }
        return String.join(", ", parts);
    }

    /** {@code type name} of one parameter (attributes/modifiers/defaults excluded). */
    static String paramText(CSharpParser.ParameterContext p) {
        StringBuilder sb = new StringBuilder();
        if (p.type() != null) {
            sb.append(p.type().getText());
        }
        TerminalNode name = p.IDENTIFIER_TOKEN();
        if (name != null) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(name.getText());
        } else if (p.ARGLIST() != null) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(p.ARGLIST().getText());
        }
        return sb.toString();
    }
}
