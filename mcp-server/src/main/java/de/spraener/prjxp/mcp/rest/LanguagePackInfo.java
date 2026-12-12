package de.spraener.prjxp.mcp.rest;

/** One resolved language of the hub, as shown on the dashboard. */
public record LanguagePackInfo(String language, String mimeType, boolean prose, boolean external) {
}
