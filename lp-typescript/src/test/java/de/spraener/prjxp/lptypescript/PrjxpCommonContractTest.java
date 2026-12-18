package de.spraener.prjxp.lptypescript;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plugin contract: the main source set must stay free of Spring and Lombok —
 * the plugin is instantiated no-arg inside an isolating class loader, no Spring context.
 */
class PrjxpCommonContractTest {

    private static final Path MAIN_SOURCES = Path.of("src", "main", "java");

    @Test
    void mainSourcesExist() {
        assertThat(MAIN_SOURCES.toFile()).isDirectory();
    }

    @Test
    void noSpringOrLombokImportsInMainSources() throws Exception {
        List<String> violations = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(MAIN_SOURCES)) {
            for (Path path : (Iterable<Path>) paths.filter(p -> p.toString().endsWith(".java"))::iterator) {
                for (String line : Files.readAllLines(path)) {
                    String trimmed = line.strip();
                    if (trimmed.startsWith("import org.springframework.") || trimmed.startsWith("import lombok.")) {
                        violations.add(path + ": " + trimmed);
                    }
                }
            }
        }
        assertThat(violations).isEmpty();
    }
}
