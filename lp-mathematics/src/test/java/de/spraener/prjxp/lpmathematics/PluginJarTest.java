package de.spraener.prjxp.lpmathematics;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the two things that break a plugin JAR silently at load time: a missing SPI
 * registration (the pack never appears) and a bundled copy of the host API (class identity
 * breaks and the host rejects the pack).
 */
class PluginJarTest {

    private static final String SERVICE_ENTRY =
            "META-INF/services/de.spraener.prjxp.common.language.LanguagePackProvider";
    private static final File JAR = new File("build/libs/lp-mathematics-plugin.jar");

    @Test
    void jarExists() {
        assertThat(JAR).exists();
    }

    @Test
    void jarContainsTheServiceRegistration() throws Exception {
        try (JarFile jar = new JarFile(JAR)) {
            JarEntry entry = jar.getJarEntry(SERVICE_ENTRY);
            assertThat(entry).as("SPI registration %s", SERVICE_ENTRY).isNotNull();
            String content = new String(jar.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
            assertThat(content).contains("de.spraener.prjxp.lpmathematics.MathematicsLanguagePackProvider");
        }
    }

    @Test
    void jarDoesNotBundleTheHostApi() throws Exception {
        List<String> bundled = new ArrayList<>();
        try (JarFile jar = new JarFile(JAR)) {
            jar.stream()
                    .map(JarEntry::getName)
                    .filter(name -> name.startsWith("de/spraener/prjxp/common/"))
                    .forEach(bundled::add);
        }
        assertThat(bundled).as("host API must come from the host, not the plugin JAR").isEmpty();
    }
}
