package de.spraener.prjxp.lpjcl;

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
    private static final File JAR = new File("build/libs/lp-jcl-plugin.jar");
    private static final String SPI_FILE = "META-INF/services/de.spraener.prjxp.common.language.LanguagePackProvider";

    @Test void fatJarExists() { assertThat(JAR).exists().isFile(); }

    @Test void containsPackClasses() throws Exception {
        try (JarFile jar = new JarFile(JAR)) {
            assertThat(jar.getEntry("de/spraener/prjxp/lpjcl/JclLanguagePackProvider.class"))
                .as("JclLanguagePackProvider").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpjcl/JclLanguagePack.class"))
                .as("JclLanguagePack").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpjcl/JclCodeChunker.class"))
                .as("JclCodeChunker").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpjcl/JclCodeGraphBuilder.class"))
                .as("JclCodeGraphBuilder").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpjcl/JclRetriever.class"))
                .as("JclRetriever").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpjcl/JclFileViewProvider.class"))
                .as("JclFileViewProvider").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpjcl/JclSourceSkeletonizer.class"))
                .as("JclSourceSkeletonizer").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpjcl/JclCodeSection.class"))
                .as("JclCodeSection").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpjcl/JclMemberIds.class"))
                .as("JclMemberIds").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpjcl/syntax/JclSourceReader.class"))
                .as("JclSourceReader").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpjcl/syntax/JclStructureScanner.class"))
                .as("JclStructureScanner").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lpjcl/syntax/JclFileModel.class"))
                .as("JclFileModel").isNotNull();
        }
    }

    @Test void containsSpiFileNamingProvider() throws Exception {
        try (JarFile jar = new JarFile(JAR)) {
            ZipEntry entry = jar.getEntry(SPI_FILE);
            assertThat(entry).as(SPI_FILE).isNotNull();
            try (InputStream in = jar.getInputStream(entry)) {
                String content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                assertThat(content).contains("de.spraener.prjxp.lpjcl.JclLanguagePackProvider");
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
