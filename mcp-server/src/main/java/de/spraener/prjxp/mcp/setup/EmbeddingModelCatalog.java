package de.spraener.prjxp.mcp.setup;

import java.util.List;

/** Models an embedding provider offers for the setup wizard's model picker. */
public record EmbeddingModelCatalog(String type, String apiBaseURL, List<String> models) {
}
