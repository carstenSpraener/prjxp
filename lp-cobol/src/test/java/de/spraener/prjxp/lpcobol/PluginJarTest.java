package de.spraener.prjxp.lpcobol;

import org.junit.jupiter.api.Test;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import static org.assertj.core.api.Assertions.assertThat;

class PluginJarTest {
    private static final File JAR = new File("build/libs/lp-cobol-plugin.jar");
    private static final String SPI_FILE = "META-INF/services/de.spraener.prjxp.common.language.LanguagePackProvider";

    @Test void fatJarExists() { assertThat(JAR).exists().isFile(); }

    @Test void containsPackClasses() throws Exception {
        try (JarFile jar = new JarFile(JAR)) {
            assertThat(jar.getEntry("de/spraener/prjxp/lpcobol/CobolLanguagePackProvider.class"))
                .as("CobolLanguagePackProvider").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpcobol/CobolLanguagePack.class"))
                .as("CobolLanguagePack").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpcobol/CobolCodeChunker.class"))
                .as("CobolCodeChunker").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpcobol/CobolBmsChunker.class"))
                .as("CobolBmsChunker").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpcobol/CobolCodeGraphBuilder.class"))
                .as("CobolCodeGraphBuilder").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpcobol/CobolRetriever.class"))
                .as("CobolRetriever").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpcobol/CobolFileViewProvider.class"))
                .as("CobolFileViewProvider").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpcobol/CobolSourceSkeletonizer.class"))
                .as("CobolSourceSkeletonizer").isNotNull();
        }
    }

    @Test void containsSpiFileNamingProvider() throws Exception {
        try (JarFile jar = new JarFile(JAR)) {
            ZipEntry entry = jar.getEntry(SPI_FILE);
            assertThat(entry).as(SPI_FILE).isNotNull();
            try (InputStream in = jar.getInputStream(entry)) {
                String content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                assertThat(content).contains("de.spraener.prjxp.lpcobol.CobolLanguagePackProvider");
            }
        }
    }

    @Test void excludesHostApiAndLogging() throws Exception {
        try (JarFile jar = new JarFile(JAR)) {
            List<String> violations = new ArrayList<>();
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (name.startsWith("de/spraener/prjxp/common/")
                        || name.startsWith("org/slf4j/")
                        || name.startsWith("org/springframework/")
                        || name.startsWith("dev/langchain/")) {
                    violations.add(name);
                }
            }
            assertThat(violations).isEmpty();
        }
    }
}
