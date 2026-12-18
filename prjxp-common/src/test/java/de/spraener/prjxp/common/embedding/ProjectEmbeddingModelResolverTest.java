package de.spraener.prjxp.common.embedding;

import de.spraener.prjxp.common.config.ConfigSecretResolver;
import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.config.ProjectDefinition;
import dev.langchain4j.model.embedding.EmbeddingModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProjectEmbeddingModelResolverTest {

    @TempDir
    Path directory;

    private PrjXPConfig cfg;
    private ProjectEmbeddingModelResolver resolver;

    @BeforeEach
    void setUp() {
        cfg = new PrjXPConfig();
        cfg.getEmbedding().setType(PrjXPConfig.EmbeddingModelType.OPEN_AI);
        cfg.getEmbedding().setApiBaseURL("http://global-host:1234/v1");
        cfg.getEmbedding().setApiKey("global-key");
        cfg.getEmbedding().setModelName("global-model");
        cfg.getEmbedding().setTimeout(20);
        cfg.getEmbedding().setMaxSegmentsPerBatch(16);
        cfg.getEmbedding().setQueryPrompt("Represent this sentence for searching relevant passages: ");
        cfg.getEmbeddingStoreLucene().setVectorDimension(1024);
        // Deterministic factory: an empty, isolated .env file (no host secrets).
        resolver = new ProjectEmbeddingModelResolver(cfg,
                new EmbeddingModelFactory(new ConfigSecretResolver(directory.resolve(".env"))));
    }

    @Test
    void withoutOverridesTheProfileEqualsTheGlobalProfile() {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("plain");

        EmbeddingProfile profile = resolver.profileOf(def);
        EmbeddingProfile global = resolver.globalProfile();

        assertThat(profile).isEqualTo(global);
        assertThat(profile.inherited()).isTrue();
        assertThat(profile.modelName()).isEqualTo("global-model");
        assertThat(profile.serverType()).isEqualTo("OPEN_AI");
        assertThat(profile.apiBaseURL()).isEqualTo("http://global-host:1234/v1");
        assertThat(profile.dimension()).isEqualTo(1024);
        assertThat(profile.timeoutSecs()).isEqualTo(20);
        assertThat(profile.queryPrompt()).isEqualTo("Represent this sentence for searching relevant passages: ");
    }

    @Test
    void aModelOverrideChangesNothingElse() {
        ProjectDefinition def = new ProjectDefinition();
        def.setEmbeddingModel("project-model");

        EmbeddingProfile profile = resolver.profileOf(def);

        assertThat(profile.modelName()).isEqualTo("project-model");
        assertThat(profile.apiBaseURL()).isEqualTo("http://global-host:1234/v1");
        assertThat(profile.dimension()).isEqualTo(1024);
        assertThat(profile.queryPrompt()).isEqualTo("Represent this sentence for searching relevant passages: ");
        assertThat(profile.inherited()).isFalse();
    }

    @Test
    void anEmptyQueryPromptStaysEmptyAndNullInherits() {
        ProjectDefinition explicitEmpty = new ProjectDefinition();
        explicitEmpty.setEmbeddingQueryPrompt("");
        assertThat(resolver.profileOf(explicitEmpty).queryPrompt()).isEmpty();

        ProjectDefinition inherit = new ProjectDefinition();
        assertThat(resolver.profileOf(inherit).queryPrompt())
                .isEqualTo("Represent this sentence for searching relevant passages: ");
    }

    @Test
    void allProjectFieldsOverrideTheirGlobalCounterpart() {
        ProjectDefinition def = new ProjectDefinition();
        def.setEmbeddingModel("bge-m3");
        def.setEmbeddingType("OLLAMA");
        def.setEmbeddingApiBaseURL("http://project-host:11434");
        def.setEmbeddingApiKey("project-key");
        def.setEmbeddingDimension(768);
        def.setEmbeddingTimeout(90);
        def.setEmbeddingQueryPrompt("");

        EmbeddingProfile profile = resolver.profileOf(def);

        assertThat(profile.serverType()).isEqualTo("OLLAMA");
        assertThat(profile.apiBaseURL()).isEqualTo("http://project-host:11434");
        assertThat(profile.modelName()).isEqualTo("bge-m3");
        assertThat(profile.dimension()).isEqualTo(768);
        assertThat(profile.timeoutSecs()).isEqualTo(90);
        assertThat(profile.queryPrompt()).isEmpty();
    }

    @Test
    void theClientKeyIsStableSecretFreeAndConfigSensitive() {
        ProjectDefinition a = new ProjectDefinition();
        a.setEmbeddingModel("m");
        ProjectDefinition b = new ProjectDefinition();
        b.setEmbeddingModel("m");
        b.setEmbeddingApiKey("global-key");

        String key = resolver.profileOf(a).clientKey();
        assertThat(resolver.profileOf(b).clientKey()).isEqualTo(key);
        assertThat(key).doesNotContain("global-key");

        ProjectDefinition otherKey = new ProjectDefinition();
        otherKey.setEmbeddingModel("m");
        otherKey.setEmbeddingApiKey("different-key");
        assertThat(resolver.profileOf(otherKey).clientKey()).isNotEqualTo(key);

        ProjectDefinition otherModel = new ProjectDefinition();
        otherModel.setEmbeddingModel("other");
        assertThat(resolver.profileOf(otherModel).clientKey()).isNotEqualTo(key);
    }

    @Test
    void theModelIsCachedPerClientKey() {
        ProjectDefinition def = new ProjectDefinition();
        def.setEmbeddingModel("m");
        ProjectDefinition same = new ProjectDefinition();
        same.setEmbeddingModel("m");
        ProjectDefinition other = new ProjectDefinition();
        other.setEmbeddingModel("other");

        EmbeddingModel first = resolver.modelFor(def);
        assertThat(resolver.modelFor(same)).isSameAs(first);
        assertThat(resolver.modelFor(other)).isNotSameAs(first);
    }

    @Test
    void anUnknownTypeFailsWithTheOffendingValue() {
        ProjectDefinition def = new ProjectDefinition();
        def.setEmbeddingType("GEMINI");

        assertThatThrownBy(() -> resolver.profileOf(def))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("GEMINI");
    }

    @Test
    void theGlobalConfigurationIsNeverMutated() {
        cfg.getEmbedding().setQueryPrompt("global-prompt");
        cfg.getEmbedding().setDimensions(512);
        ProjectDefinition def = new ProjectDefinition();
        def.setEmbeddingModel("project-model");
        def.setEmbeddingApiKey("project-key");
        def.setEmbeddingQueryPrompt("");

        resolver.profileOf(def);
        resolver.modelFor(def);

        assertThat(cfg.getEmbedding().getModelName()).isEqualTo("global-model");
        assertThat(cfg.getEmbedding().getApiKey()).isEqualTo("global-key");
        assertThat(cfg.getEmbedding().getQueryPrompt()).isEqualTo("global-prompt");
        assertThat(cfg.getEmbedding().getDimensions()).isEqualTo(512);
    }
}
