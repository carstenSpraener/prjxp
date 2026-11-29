package de.spraener.prjxp.chuno.code.java;

import com.github.javaparser.ParseProblemException;
import com.github.javaparser.ast.CompilationUnit;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JavaParserFactoryTest {

    private final JavaParserFactory uut = new JavaParserFactory();

    @Test
    void parseStringWithValidCodeReturnsCompilationUnit() {
        CompilationUnit cu = uut.parse("package demo;\npublic class Foo {}\n");

        assertThat(cu.getPackageDeclaration()).isPresent();
        assertThat(cu.getTypes()).hasSize(1);
        assertThat(cu.getTypes().get(0).getNameAsString()).isEqualTo("Foo");
    }

    @Test
    void parseStringWithBrokenCodeThrowsParseProblemException() {
        assertThatThrownBy(() -> uut.parse("package demo;\npublic class Broken {\n"))
                .isInstanceOf(ParseProblemException.class);
    }

    @Test
    void parseFileWithValidCodeReturnsCompilationUnit() throws Exception {
        Path dir = Files.createTempDirectory("jpf-test");
        Path file = dir.resolve("Bar.java");
        Files.writeString(file, "package demo;\npublic class Bar {}\n");

        CompilationUnit cu = uut.parse(file.toFile());

        assertThat(cu.getTypes().get(0).getNameAsString()).isEqualTo("Bar");
    }

    @Test
    void parseFileWithBrokenCodeThrowsParseProblemException() throws Exception {
        Path dir = Files.createTempDirectory("jpf-test");
        Path file = dir.resolve("Broken.java");
        Files.writeString(file, "package demo;\npublic class Broken {\n");

        assertThatThrownBy(() -> uut.parse(file.toFile()))
                .isInstanceOf(ParseProblemException.class);
    }

    @Test
    void parseMissingFileThrowsFileNotFound() {
        assertThatThrownBy(() -> uut.parse(new File("does-not-exert-12345.java")))
                .isInstanceOf(java.io.FileNotFoundException.class);
    }
}
