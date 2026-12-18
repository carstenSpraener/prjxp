package de.spraener.prjxp.mcp.setup;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Covers the setup wizard's model discovery: URL derivation, catalogue parsing for both
 * provider families, placeholder resolution and the "provider unreachable" contract.
 */
class EmbeddingModelDiscoveryServiceTest {

    private HttpServer server;
    private int port;
    private volatile int status = 200;
    private volatile String body = "{}";
    private volatile int infoStatus = 404;
    private volatile String infoBody = "{}";
    private ConfigurationStore store;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            boolean info = exchange.getRequestURI().getPath().endsWith("/info");
            byte[] payload = (info ? infoBody : body).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(info ? infoStatus : status, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });
        server.start();
        port = server.getAddress().getPort();
        store = mock(ConfigurationStore.class);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private String base() {
        return "http://127.0.0.1:" + port;
    }

    private EmbeddingModelDiscoveryService service() {
        return new EmbeddingModelDiscoveryService(store);
    }

    @Test
    void listsOpenAiCompatibleModelsSortedAndDistinct() {
        body = """
                {"object":"list","data":[
                  {"id":"zeta"},{"id":"alpha"},{"id":"zeta"},{"id":""}]}
                """;
        EmbeddingModelCatalog catalog = service().list("OPEN_AI", base());
        assertThat(catalog.models()).containsExactly("alpha", "zeta");
        assertThat(catalog.type()).isEqualTo("OPEN_AI");
        assertThat(catalog.apiBaseURL()).isEqualTo(base());
    }

    @Test
    void listsOllamaModelsFallingBackToTheModelField() {
        body = """
                {"models":[{"name":"llama3"},{"model":"mxbai-embed-large"},{"name":""}]}
                """;
        EmbeddingModelCatalog catalog = service().list("OLLAMA", base() + "/v1");
        assertThat(catalog.models()).containsExactly("llama3", "mxbai-embed-large");
    }

    @Test
    void rejectsUnsupportedTypeAndMissingBaseUrl() {
        assertThatThrownBy(() -> service().list("HUGGINGFACE", base()))
                .isInstanceOf(SetupException.class)
                .hasMessageContaining("Unsupported embedding type");
        assertThatThrownBy(() -> service().list(null, base()))
                .isInstanceOf(SetupException.class);
        assertThatThrownBy(() -> service().list("OPEN_AI", "   "))
                .isInstanceOf(SetupException.class)
                .hasMessageContaining("required");
    }

    @Test
    void resolvesPlaceholderBaseUrlsThroughTheStore() throws IOException {
        body = "{\"data\":[{\"id\":\"mxbai\"}]}";
        when(store.resolve("${EMBEDDING_API_BASE_URL}")).thenReturn(base());
        assertThat(service().list("OPEN_AI", "${EMBEDDING_API_BASE_URL}").models())
                .containsExactly("mxbai");
    }

    @Test
    void unresolvablePlaceholderIsReportedAsUnreachable() throws IOException {
        when(store.resolve(anyString())).thenThrow(new IOException("missing"));
        assertThatThrownBy(() -> service().list("OPEN_AI", "${MISSING}"))
                .isInstanceOf(SetupException.class)
                .hasMessageContaining("Cannot resolve");
    }

    @Test
    void fallsBackToTeiInfoWhenModelsRouteIsMissing() {
        status = 404;
        body = "404 page not found";
        infoStatus = 200;
        infoBody = """
                {"model_id":"/models/bge-m3","served_model_name":"bge-m3",
                 "model_dtype":"float32","model_type":{"embedding":{"pooling":"cls"}}}
                """;
        EmbeddingModelCatalog catalog = service().list("OPEN_AI", base() + "/v1");
        assertThat(catalog.models()).containsExactly("bge-m3");
        assertThat(catalog.apiBaseURL()).isEqualTo(base() + "/v1");
    }

    @Test
    void teiInfoFallsBackToModelIdWhenServedNameIsAbsent() {
        status = 405;
        body = "";
        infoStatus = 200;
        infoBody = "{\"model_id\":\"BAAI/bge-m3\"}";
        assertThat(service().list("OPEN_AI", base()).models())
                .containsExactly("BAAI/bge-m3");
    }

    @Test
    void reportsUnreachableWhenTeiInfoAlsoFails() {
        status = 404;
        body = "not found";
        infoStatus = 404;
        infoBody = "not found";
        assertThatThrownBy(() -> service().list("OPEN_AI", base()))
                .isInstanceOf(SetupException.class)
                .hasMessageContaining("/info")
                .satisfies(e -> assertThat(((SetupException) e).status()).isEqualTo(502));
    }

    @Test
    void teiInfoWithInvalidJsonIsReported() {
        status = 404;
        body = "not found";
        infoStatus = 200;
        infoBody = "not json";
        assertThatThrownBy(() -> service().list("OPEN_AI", base()))
                .isInstanceOf(SetupException.class)
                .hasMessageContaining("invalid model info");
    }

    @Test
    void emptyCatalogueReports404() {
        body = "{\"data\":[]}";
        assertThatThrownBy(() -> service().list("OPEN_AI", base()))
                .isInstanceOf(SetupException.class)
                .satisfies(e -> assertThat(((SetupException) e).status()).isEqualTo(404));
    }

    @Test
    void nonSuccessfulStatusIsReportedAsUnreachable() {
        status = 503;
        body = "unavailable";
        assertThatThrownBy(() -> service().list("OPEN_AI", base()))
                .isInstanceOf(SetupException.class)
                .satisfies(e -> assertThat(((SetupException) e).status()).isEqualTo(502));
    }

    @Test
    void invalidJsonIsReportedAsInvalidModelList() {
        body = "not json";
        assertThatThrownBy(() -> service().list("OPEN_AI", base()))
                .isInstanceOf(SetupException.class)
                .hasMessageContaining("invalid model list");
    }

    @Test
    void deadProviderIsReportedAsUnreachable() throws IOException {
        int deadPort;
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
            deadPort = socket.getLocalPort();
        }
        assertThatThrownBy(() -> service().list("OPEN_AI", "http://127.0.0.1:" + deadPort))
                .isInstanceOf(SetupException.class)
                .hasMessageContaining("not reachable");
    }

    @Test
    void derivesCatalogueUrlsForBothProviderFamilies() {
        assertThat(EmbeddingModelDiscoveryService.modelsUrl("OLLAMA", "http://host:11434/"))
                .isEqualTo("http://host:11434/api/tags");
        assertThat(EmbeddingModelDiscoveryService.modelsUrl("OLLAMA", "http://host:11434/v1"))
                .isEqualTo("http://host:11434/api/tags");
        assertThat(EmbeddingModelDiscoveryService.modelsUrl("OPEN_AI", "http://host:1234"))
                .isEqualTo("http://host:1234/v1/models");
        assertThat(EmbeddingModelDiscoveryService.modelsUrl("OPEN_AI", "http://host:1234/v1/"))
                .isEqualTo("http://host:1234/v1/models");
        assertThat(EmbeddingModelDiscoveryService.modelsUrl("OPEN_AI", null))
                .isEqualTo("/v1/models");
        assertThat(EmbeddingModelDiscoveryService.infoUrl("http://host:8080/v1"))
                .isEqualTo("http://host:8080/info");
        assertThat(EmbeddingModelDiscoveryService.infoUrl("http://host:8080/v1/"))
                .isEqualTo("http://host:8080/info");
        assertThat(EmbeddingModelDiscoveryService.infoUrl("http://host:8080"))
                .isEqualTo("http://host:8080/info");
    }

    @Test
    void parseToleratesMissingSections() {
        assertThat(EmbeddingModelDiscoveryService.parse("OPEN_AI", "{}")).isEqualTo(List.of());
        assertThat(EmbeddingModelDiscoveryService.parse("OLLAMA", "{}")).isEqualTo(List.of());
    }

    @Test
    void toStringDoesNotLeakConfiguration() {
        assertThat(service().toString()).isEqualTo("EmbeddingModelDiscoveryService[read-only]");
    }
}
