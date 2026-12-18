package de.spraener.prjxp.common.embedding;

/**
 * The fully resolved embedding configuration of one project: the global
 * {@code prjxp.embedding} values merged with the project's overrides.
 *
 * <p>The query prompt is already merged — {@code null} is never returned. An
 * absent project value falls back to the global prompt; an explicit empty
 * string stays empty (models such as bge-m3 or e5 must not receive a prefix).
 *
 * @param serverType  {@code OLLAMA} or {@code OPEN_AI}
 * @param modelName   the model that embeds documents and queries of this project
 * @param apiBaseURL  OpenAI-compatible / Ollama base URL
 * @param dimension   output vector dimension, used for the shared index check and
 *                    for placeholder vectors (never probed from the model)
 * @param timeoutSecs request timeout
 * @param queryPrompt retrieval-only instruction prefix; may be empty, never null
 * @param clientKey   stable identity of the HTTP client configuration, used as the
 *                    model cache key; contains a digest of the API key, never the key
 * @param inherited   true when the project declares no override at all
 */
public record EmbeddingProfile(String serverType, String modelName, String apiBaseURL,
                               int dimension, int timeoutSecs, String queryPrompt,
                               String clientKey, boolean inherited) {
}
