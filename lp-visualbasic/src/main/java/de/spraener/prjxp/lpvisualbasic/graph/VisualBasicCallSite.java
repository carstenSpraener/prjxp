package de.spraener.prjxp.lpvisualbasic.graph;

/**
 * A single call site extracted from a member body, before resolution.
 *
 * <p>{@code receiverText} is {@code null} for an unqualified call, {@code "."} for a
 * {@code With}-relative call, {@code "New"} for a constructor, or the receiver identifier
 * ({@code Me}, {@code MyBase}, {@code MyClass}, or a variable name).
 *
 * @param receiverText the receiver text, see above
 * @param memberName   the called member name (or the type text for a constructor)
 * @param parenless    {@code true} for a parenless call (no {@code ()} after the name)
 * @param line         the 0-based physical line of the call site
 */
public record VisualBasicCallSite(String receiverText, String memberName,
                                  boolean parenless, int line) {
}
