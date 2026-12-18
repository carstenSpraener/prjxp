package de.spraener.prjxp.common.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DotEnvEnvironmentPostProcessorTest {

    private static StandardEnvironment environment() {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("testOsEnv", Map.of()));
        return env;
    }

    private static Map<String, String> entries(String... keyValue) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValue.length; i += 2) {
            map.put(keyValue[i], keyValue[i + 1]);
        }
        return map;
    }

    @Test
    void resolvesCanonicalNamesFromUnderscoreKeys() {
        StandardEnvironment env = environment();
        DotEnvEnvironmentPostProcessor.addDotEnvSource(env, entries(
                "PRJXP_EMBEDDING_API_BASE_URL", "http://localhost:1234/v1",
                "PRJXP_EMBEDDING_MODEL_NAME", "text-embedding-mxbai-embed-large-v1",
                "PRJXP_EMBEDDING_TYPE", "OPEN_AI"));

        assertThat(env.getProperty("prjxp.embedding.api-base-url")).isEqualTo("http://localhost:1234/v1");
        assertThat(env.getProperty("prjxp.embedding.model-name")).isEqualTo("text-embedding-mxbai-embed-large-v1");
        assertThat(env.getProperty("prjxp.embedding.type")).isEqualTo("OPEN_AI");
    }

    @Test
    void bindsThroughTheConfigurationPropertiesBinder() {
        StandardEnvironment env = environment();
        DotEnvEnvironmentPostProcessor.addDotEnvSource(env, entries(
                "PRJXP_EMBEDDING_API_BASE_URL", "http://localhost:1234/v1",
                "PRJXP_EMBEDDING_MODEL_NAME", "text-embedding-mxbai-embed-large-v1"));

        PrjXPConfig config = org.springframework.boot.context.properties.bind.Binder
                .get(env)
                .bind("prjxp", org.springframework.boot.context.properties.bind.Bindable.of(PrjXPConfig.class))
                .orElseGet(PrjXPConfig::new);

        assertThat(config.getEmbedding().getApiBaseURL()).isEqualTo("http://localhost:1234/v1");
        assertThat(config.getEmbedding().getModelName()).isEqualTo("text-embedding-mxbai-embed-large-v1");
    }

    @Test
    void realEnvironmentWinsOverDotEnvButDotEnvWinsOverConfigData() {
        StandardEnvironment env = environment();
        env.getPropertySources().addBefore(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new org.springframework.core.env.SystemEnvironmentPropertySource("realEnv",
                        Map.of("PRJXP_EMBEDDING_TYPE", "OLLAMA")));
        env.getPropertySources().addLast(new MapPropertySource("configData",
                Map.of("prjxp.embedding.type", "OPEN_AI")));

        DotEnvEnvironmentPostProcessor.addDotEnvSource(env, entries("PRJXP_EMBEDDING_TYPE", "OPEN_AI"));

        // real OS environment beats .env
        assertThat(env.getProperty("prjxp.embedding.type")).isEqualTo("OLLAMA");
        // .env beats a configuration file that declares the same key
        StandardEnvironment second = environment();
        second.getPropertySources().addLast(new MapPropertySource("configData",
                Map.of("prjxp.embedding.type", "OLLAMA")));
        DotEnvEnvironmentPostProcessor.addDotEnvSource(second, entries("PRJXP_EMBEDDING_TYPE", "OPEN_AI"));
        assertThat(second.getProperty("prjxp.embedding.type")).isEqualTo("OPEN_AI");
    }

    @Test
    void duplicateRegistrationAndEmptyEntriesAreIgnored() {
        StandardEnvironment env = environment();
        DotEnvEnvironmentPostProcessor.addDotEnvSource(env, entries("PRJXP_EMBEDDING_TYPE", "OPEN_AI"));
        DotEnvEnvironmentPostProcessor.addDotEnvSource(env, entries("PRJXP_EMBEDDING_TYPE", "OLLAMA"));
        assertThat(env.getProperty("prjxp.embedding.type")).isEqualTo("OPEN_AI");

        StandardEnvironment untouched = environment();
        DotEnvEnvironmentPostProcessor.addDotEnvSource(untouched, Map.of());
        DotEnvEnvironmentPostProcessor.addDotEnvSource(untouched, null);
        DotEnvEnvironmentPostProcessor.addDotEnvSource(null, entries("A", "B"));
        assertThat(untouched.getPropertySources().contains(DotEnvEnvironmentPostProcessor.PROPERTY_SOURCE_NAME))
                .isFalse();
    }

    @Test
    void relaxedNamesCoverMergedGroupingsForMultiWordFields() {
        Map<String, Object> names = DotEnvEnvironmentPostProcessor.relaxedNames(entries(
                "PRJXP_EMBEDDING_API_BASE_URL", "http://localhost:1234/v1",
                "EMBEDDING_API_KEY", "ignored"));

        assertThat(names)
                .containsEntry("prjxp.embedding.api.base.url", "http://localhost:1234/v1")
                .containsEntry("prjxp.embedding.apibaseurl", "http://localhost:1234/v1")
                .containsEntry("prjxp.embedding.api.baseurl", "http://localhost:1234/v1")
                .doesNotContainKey("prjxp.embedding.api.key");
    }

    @Test
    void nullValuesInTheFileAreSkipped() {
        StandardEnvironment env = environment();
        Map<String, String> withNull = new LinkedHashMap<>();
        withNull.put("PRJXP_EMBEDDING_TYPE", null);
        DotEnvEnvironmentPostProcessor.addDotEnvSource(env, withNull);
        assertThat(env.getPropertySources().contains(DotEnvEnvironmentPostProcessor.PROPERTY_SOURCE_NAME))
                .isFalse();
    }
}
