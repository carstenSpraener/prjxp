package de.spraener.prjxp.mcp.setup;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class EmbeddingModelDiscoveryServiceTest {
    @Test
    void ollamaUsesItsNativeCatalogueEndpointWithOrWithoutV1() {
        assertThat(EmbeddingModelDiscoveryService.modelsUrl("OLLAMA", "http://localhost:11434"))
                .isEqualTo("http://localhost:11434/api/tags");
        assertThat(EmbeddingModelDiscoveryService.modelsUrl("OLLAMA", "http://localhost:11434/v1/"))
                .isEqualTo("http://localhost:11434/api/tags");
    }

    @Test
    void openAiCompatibleProvidersUseV1ModelsWithOrWithoutV1() {
        assertThat(EmbeddingModelDiscoveryService.modelsUrl("OPEN_AI", "http://localhost:1234"))
                .isEqualTo("http://localhost:1234/v1/models");
        assertThat(EmbeddingModelDiscoveryService.modelsUrl("OPEN_AI", "http://localhost:1234/v1/"))
                .isEqualTo("http://localhost:1234/v1/models");
        assertThat(EmbeddingModelDiscoveryService.modelsUrl("OPEN_AI", "https://api.example.com/v1"))
                .isEqualTo("https://api.example.com/v1/models");
    }

    @Test
    void parsesEachProvidersModelShapeSortedAndDeduplicated() {
        assertThat(EmbeddingModelDiscoveryService.parse("OLLAMA",
                "{\"models\":[{\"name\":\"bge-m3\"},{\"model\":\"mxbai\"},{\"name\":\"bge-m3\"}]}"))
                .containsExactly("bge-m3", "mxbai");
        assertThat(EmbeddingModelDiscoveryService.parse("OPEN_AI",
                "{\"object\":\"list\",\"data\":[{\"id\":\"text-embedding-3-small\"},{\"id\":\"text-embedding-3-large\"}]}"))
                .containsExactly("text-embedding-3-large", "text-embedding-3-small");
    }

    @Test
    void rejectsMalformedCatalogueBodies() {
        SetupException error = catchThrowableOfType(SetupException.class,
                () -> EmbeddingModelDiscoveryService.parse("OPEN_AI", "not json"));
        assertThat(error.code()).isEqualTo("MODELS_UNREACHABLE");
        assertThat(error.step()).isEqualTo("embedding");
    }
}
