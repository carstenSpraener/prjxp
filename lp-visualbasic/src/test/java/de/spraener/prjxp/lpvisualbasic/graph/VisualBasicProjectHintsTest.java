package de.spraener.prjxp.lpvisualbasic.graph;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

public class VisualBasicProjectHintsTest {

    @Test
    public void emptyHasNoNamespaceAndNoDeclaredFiles() {
        VisualBasicProjectHints hints = VisualBasicProjectHints.empty();

        assertThat(hints.rootNamespace()).isNull();
        assertThat(hints.declaredFiles()).isEmpty();
    }

    @Test
    public void parsesRootNamespaceAndCompileIncludes(@TempDir Path tmp) throws Exception {
        Path vbproj = tmp.resolve("MyProject.vbproj");
        Files.writeString(vbproj, """
                <?xml version="1.0" encoding="utf-8"?>
                <Project ToolsVersion="4.0" DefaultTargets="Build" xmlns="http://schemas.microsoft.com/developer/msbuild/2003">
                  <PropertyGroup>
                    <RootNamespace>Foo.Bar</RootNamespace>
                  </PropertyGroup>
                  <ItemGroup>
                    <Compile Include="CustomerService.vb" />
                    <Compile Include="Form1.vb" />
                  </ItemGroup>
                </Project>
                """);

        VisualBasicProjectHints hints = VisualBasicProjectHints.parse(vbproj);

        assertThat(hints.rootNamespace()).isEqualTo("Foo.Bar");
        assertThat(hints.declaredFiles()).containsExactly("CustomerService.vb", "Form1.vb");
    }

    @Test
    public void returnsEmptyForMalformedXml(@TempDir Path tmp) throws Exception {
        Path vbproj = tmp.resolve("Broken.vbproj");
        Files.writeString(vbproj, "<Project><unclosed>");

        assertThat(VisualBasicProjectHints.parse(vbproj)).isEqualTo(VisualBasicProjectHints.empty());
    }

    @Test
    public void returnsEmptyForMissingFile(@TempDir Path tmp) {
        assertThat(VisualBasicProjectHints.parse(tmp.resolve("nope.vbproj")))
                .isEqualTo(VisualBasicProjectHints.empty());
    }

    @Test
    public void returnsEmptyWhenNothingRecognizable(@TempDir Path tmp) throws Exception {
        Path vbproj = tmp.resolve("Empty.vbproj");
        Files.writeString(vbproj, "<Project></Project>");

        assertThat(VisualBasicProjectHints.parse(vbproj)).isEqualTo(VisualBasicProjectHints.empty());
    }
}
