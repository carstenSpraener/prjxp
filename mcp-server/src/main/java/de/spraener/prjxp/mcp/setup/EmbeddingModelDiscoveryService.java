package de.spraener.prjxp.mcp.setup;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Lists the embedding models a configured provider currently offers. The setup wizard uses
 * this so the operator can pick a model name instead of having to know it by heart.
 *
 * <p>The catalogue endpoint depends on the selected provider: Ollama lists its models
 * under {@code /api/tags}, while OpenAI-compatible servers (llama.cpp, LM Studio, vLLM)
 * use {@code /v1/models}. Text Embeddings Inference (TEI) implements the OpenAI
 * embedding route but has no {@code /v1/models}; when that route answers 404/405 the
 * probe falls back to TEI's {@code /info} endpoint, which names the served model in
 * {@code served_model_name} / {@code model_id}. The probe is read-only and never loads
 * a model, so a provider that does not implement either endpoint simply reports
 * "unreachable" and the operator keeps typing the name manually.
 */
@Service
public class EmbeddingModelDiscoveryService {
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(6);
    private static final Set<String> TYPES = Set.of("OLLAMA", "OPEN_AI");

    private final ConfigurationStore store;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();

    private record FetchResult(int status, String body) {}

    public EmbeddingModelDiscoveryService(ConfigurationStore store) {
        this.store = store;
    }

    public EmbeddingModelCatalog list(String type, String apiBaseURL) {
        if (type == null || !TYPES.contains(type))
            throw new SetupException("INVALID_REQUEST", "embedding", 400, "Unsupported embedding type");
        String base = resolve(apiBaseURL);
        String url = modelsUrl(type, base);
        FetchResult result = send(url);
        List<String> models;
        if (result.status() / 100 == 2) {
            models = parse(type, result.body());
        } else if ("OPEN_AI".equals(type) && (result.status() == 404 || result.status() == 405)) {
            // Raw TEI serves /v1/embeddings but not /v1/models; /info names the model.
            String infoUrl = infoUrl(base);
            FetchResult info = send(infoUrl);
            if (info.status() / 100 != 2)
                throw unreachable(info.status(), infoUrl);
            models = parseInfo(info.body());
        } else {
            throw unreachable(result.status(), url);
        }
        if (models.isEmpty())
            throw new SetupException("MODELS_EMPTY", "embedding", 404,
                    "No models found at " + base);
        return new EmbeddingModelCatalog(type, base, models);
    }

    /**
     * Ollama exposes its native catalogue under {@code /api/tags}; OpenAI-compatible
     * servers list {@code /v1/models}. Accept a base URL with or without the trailing
     * {@code /v1}, because both spellings are common in provider docs.
     */
    static String modelsUrl(String type, String base) {
        String normalized = normalize(base);
        if ("OLLAMA".equals(type)) {
            if (normalized.endsWith("/v1")) normalized = normalized.substring(0, normalized.length() - 3);
            return normalized + "/api/tags";
        }
        return (normalized.endsWith("/v1") ? normalized : normalized + "/v1") + "/models";
    }

    /**
     * TEI's {@code /info} lives at the server root, not below {@code /v1}.
     */
    static String infoUrl(String base) {
        String normalized = normalize(base);
        if (normalized.endsWith("/v1")) normalized = normalized.substring(0, normalized.length() - 3);
        return normalized + "/info";
    }

    private static String normalize(String base) {
        String normalized = base == null ? "" : base.trim();
        while (normalized.endsWith("/")) normalized = normalized.substring(0, normalized.length() - 1);
        return normalized;
    }

    static List<String> parse(String type, String body) {
        try {
            JsonNode root = new ObjectMapper().readTree(body);
            List<String> names = new ArrayList<>();
            if ("OLLAMA".equals(type)) {
                for (JsonNode model : root.path("models")) {
                    String name = model.path("name").asText(model.path("model").asText(""));
                    if (!name.isBlank()) names.add(name);
                }
            } else {
                for (JsonNode model : root.path("data")) {
                    String id = model.path("id").asText("");
                    if (!id.isBlank()) names.add(id);
                }
            }
            return names.stream().distinct().sorted().toList();
        } catch (IOException error) {
            throw new SetupException("MODELS_UNREACHABLE", "embedding", 502,
                    "Provider returned an invalid model list");
        }
    }

    /**
     * Parses a TEI {@code /info} response. {@code served_model_name} is the name the
     * OpenAI-compatible route accepts; fall back to {@code model_id} for older TEI
     * builds that omit it.
     */
    static List<String> parseInfo(String body) {
        try {
            JsonNode root = new ObjectMapper().readTree(body);
            String served = root.path("served_model_name").asText("");
            if (!served.isBlank()) return List.of(served);
            String modelId = root.path("model_id").asText("");
            if (!modelId.isBlank()) return List.of(modelId);
            return List.of();
        } catch (IOException error) {
            throw new SetupException("MODELS_UNREACHABLE", "embedding", 502,
                    "Provider returned invalid model info");
        }
    }

    private String resolve(String value) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty())
            throw new SetupException("INVALID_REQUEST", "embedding", 400, "Embedding base URL is required");
        if (!trimmed.startsWith("${")) return trimmed;
        try {
            return store.resolve(trimmed);
        } catch (IOException | IllegalArgumentException error) {
            throw new SetupException("MODELS_UNREACHABLE", "embedding", 502,
                    "Cannot resolve the embedding base URL");
        }
    }

    private SetupException unreachable(int status, String url) {
        return new SetupException("MODELS_UNREACHABLE", "embedding", 502,
                "Provider answered HTTP " + status + " at " + url);
    }

    private FetchResult send(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(REQUEST_TIMEOUT)
                    .header("Accept", "application/json").GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return new FetchResult(response.statusCode(), response.body());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new SetupException("MODELS_UNREACHABLE", "embedding", 502, "Model discovery interrupted");
        } catch (IOException | IllegalArgumentException error) {
            throw new SetupException("MODELS_UNREACHABLE", "embedding", 502,
                    "Provider not reachable at " + url);
        }
    }

    @Override
    public String toString() { return "EmbeddingModelDiscoveryService[read-only]"; }
}
