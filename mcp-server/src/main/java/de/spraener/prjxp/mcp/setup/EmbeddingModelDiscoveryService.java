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
 * use {@code /v1/models}. The probe is read-only and never loads a model, so a provider
 * that does not implement the endpoint simply reports "unreachable" and the operator
 * keeps typing the name manually.
 */
@Service
public class EmbeddingModelDiscoveryService {
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(6);
    private static final Set<String> TYPES = Set.of("OLLAMA", "OPEN_AI");

    private final ConfigurationStore store;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();

    public EmbeddingModelDiscoveryService(ConfigurationStore store) {
        this.store = store;
    }

    public EmbeddingModelCatalog list(String type, String apiBaseURL) {
        if (type == null || !TYPES.contains(type))
            throw new SetupException("INVALID_REQUEST", "embedding", 400, "Unsupported embedding type");
        String base = resolve(apiBaseURL);
        String url = modelsUrl(type, base);
        List<String> models = parse(type, fetch(url));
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
        String normalized = base == null ? "" : base.trim();
        while (normalized.endsWith("/")) normalized = normalized.substring(0, normalized.length() - 1);
        if ("OLLAMA".equals(type)) {
            if (normalized.endsWith("/v1")) normalized = normalized.substring(0, normalized.length() - 3);
            return normalized + "/api/tags";
        }
        return (normalized.endsWith("/v1") ? normalized : normalized + "/v1") + "/models";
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

    private String fetch(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(REQUEST_TIMEOUT)
                    .header("Accept", "application/json").GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2)
                throw new SetupException("MODELS_UNREACHABLE", "embedding", 502,
                        "Provider answered HTTP " + response.statusCode() + " at " + url);
            return response.body();
        } catch (SetupException error) {
            throw error;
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
