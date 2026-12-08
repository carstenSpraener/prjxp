package de.spraener.prjxp.lpvisualbasic.syntax;

import java.util.List;

/**
 * A member (Sub/Function/Property) of a {@link VisualBasicType}.
 *
 * @param name           the declared name, e.g. {@code "LoadCustomer"}
 * @param idName         the id text: the bare name, or {@code name + ".overloadN"} for overloads
 * @param kind           the member kind
 * @param startLine      the 0-based line of the signature
 * @param endLine        the exclusive end line (the line after {@code End ...})
 * @param docStartLine   the 0-based line of the doc comment block, or {@code -1} when there is none
 * @param params         the parameters in declaration order
 * @param returnTypeName the return type text, or {@code null} for Sub / Property Let / Property Set
 */
public record VisualBasicMember(
        String name,
        String idName,
        VisualBasicMemberKind kind,
        int startLine,
        int endLine,
        int docStartLine,
        List<VisualBasicParam> params,
        String returnTypeName
) {
}
