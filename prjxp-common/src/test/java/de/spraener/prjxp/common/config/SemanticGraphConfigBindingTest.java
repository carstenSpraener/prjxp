package de.spraener.prjxp.common.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the Spring relaxed-binding path for
 * {@link PrjXPConfig.SemanticGraphConfig#getBoilerplateMinFiles()}: both the kebab-case YAML
 * form and the camelCase form must bind.
 */
class SemanticGraphConfigBindingTest {

    @Test
    void boilerplateMinFilesBindsFromKebabCase() {
        PrjXPConfig config = bind(Map.of("prjxp.semanticgraph.boilerplate-min-files", "5"));

        assertThat(config.getSemanticGraph().getBoilerplateMinFiles()).isEqualTo(5);
    }

    @Test
    void boilerplateMinFilesBindsFromCamelCase() {
        PrjXPConfig config = bind(Map.of("prjxp.semanticgraph.boilerplateMinFiles", "5"));

        assertThat(config.getSemanticGraph().getBoilerplateMinFiles()).isEqualTo(5);
    }

    @Test
    void boilerplateMinFilesDefaultsToThree() {
        assertThat(new PrjXPConfig().getSemanticGraph().getBoilerplateMinFiles()).isEqualTo(3);
    }

    private static PrjXPConfig bind(Map<String, Object> source) {
        Binder binder = new Binder(new MapConfigurationPropertySource(source));
        return binder.bind("prjxp", PrjXPConfig.class).get();
    }
}
