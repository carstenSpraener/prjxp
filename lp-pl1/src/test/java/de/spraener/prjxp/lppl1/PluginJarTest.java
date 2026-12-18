package de.spraener.prjxp.lppl1;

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
    private static final File JAR = new File("build/libs/lp-pl1-plugin.jar");
    private static final String SPI_FILE = "META-INF/services/de.spraener.prjxp.common.language.LanguagePackProvider";

    @Test void fatJarExists() { assertThat(JAR).exists().isFile(); }

    @Test void containsPackClasses() throws Exception {
        try (JarFile jar = new JarFile(JAR)) {
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/PliLanguagePackProvider.class"))
                .as("PliLanguagePackProvider").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/PliLanguagePack.class"))
                .as("PliLanguagePack").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/PliCodeChunker.class"))
                .as("PliCodeChunker").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/PliCodeGraphBuilder.class"))
                .as("PliCodeGraphBuilder").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/PliRetriever.class"))
                .as("PliRetriever").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/PliFileViewProvider.class"))
                .as("PliFileViewProvider").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/PliSourceSkeletonizer.class"))
                .as("PliSourceSkeletonizer").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/PliCodeSection.class"))
                .as("PliCodeSection").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/PliMemberIds.class"))
                .as("PliMemberIds").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/syntax/PliSourceReader.class"))
                .as("PliSourceReader").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/syntax/PliStructureScanner.class"))
                .as("PliStructureScanner").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/syntax/PliFileModel.class"))
                .as("PliFileModel").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/syntax/PliProcedure.class"))
                .as("PliProcedure").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/syntax/PliLabel.class"))
                .as("PliLabel").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/syntax/PliStatement.class"))
                .as("PliStatement").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/syntax/PliInclude.class"))
                .as("PliInclude").isNotNull();
            assertThat(jar.getEntry("de/spraener/prjxp/lppl1/syntax/PliSource.class"))
                .as("PliSource").isNotNull();
        }
    }

    @Test void containsSpiFileNamingProvider() throws Exception {
        try (JarFile jar = new JarFile(JAR)) {
            ZipEntry entry = jar.getEntry(SPI_FILE);
            assertThat(entry).as(SPI_FILE).isNotNull();
            try (InputStream in = jar.getInputStream(entry)) {
                String content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                assertThat(content).contains("de.spraener.prjxp.lppl1.PliLanguagePackProvider");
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
