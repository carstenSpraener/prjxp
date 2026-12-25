package de.spraener.prjxp.chuno.veto;

import de.spraener.prjxp.common.config.PrjXPConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StandardVetosTest {

    private StandardVetos vetos;
    private PrjXPConfig config;

    @BeforeEach
    void setUp() {
        config = mock(PrjXPConfig.class);
        when(config.getActiveProject()).thenReturn(Optional.empty());
        vetos = new StandardVetos(config, mock(VetoContext.class));
    }

    @Test
    void sourceFileInPackageNamedTargetIsNotBuildArtifact() {
        Path p = Path.of("src/main/java/de/spraener/nxtgen/target/CodeTarget.java");
        assertThat(vetos.isBuildArtifact(p)).isFalse();
    }

    @Test
    void gradleBuildDirectoryIsBuildArtifact() {
        Path p = Path.of("cgv19-core/build/tmp/whatever.class");
        assertThat(vetos.isBuildArtifact(p)).isTrue();
    }

    @Test
    void mavenTargetDirectoryIsBuildArtifact() {
        Path p = Path.of("module/target/classes/Foo.class");
        assertThat(vetos.isBuildArtifact(p)).isTrue();
    }

    @Test
    void sourcePathsExemptGeneratedSourcesFromTheHardCodedTargetName() {
        de.spraener.prjxp.common.config.ProjectDefinition def = mock(de.spraener.prjxp.common.config.ProjectDefinition.class);
        VetoContext ctx = mock(VetoContext.class);
        when(ctx.get()).thenReturn(def);
        when(def.getSourcePaths()).thenReturn("target/generated-sources/**");
        vetos = new StandardVetos(config, ctx);

        assertThat(vetos.isBuildArtifact(Path.of("target/generated-sources/x/Foo.java"))).isFalse();
        // the rest of target/build stays vetoed
        assertThat(vetos.isBuildArtifact(Path.of("target/classes/Foo.class"))).isTrue();
        assertThat(vetos.isBuildArtifact(Path.of("build/generated-sources/Foo.java"))).isTrue();
        // the globs are anchored at the project root: a nested module needs a leading **/
        assertThat(vetos.isBuildArtifact(Path.of("module/target/generated-sources/x/Foo.java"))).isTrue();
    }

    @Test
    void fileNameContainingTargetSubstringIsNotBuildArtifact() {
        Path p = Path.of("src/main/java/com/foo/MyTarget.java");
        assertThat(vetos.isBuildArtifact(p)).isFalse();
    }

    @Test
    void buildDirectoryUnderSrcIsNotBuildArtifact() {
        Path p = Path.of("src/test/resources/build/data.txt");
        assertThat(vetos.isBuildArtifact(p)).isFalse();
    }

    @Test
    void bareTargetSegmentIsBuildArtifact() {
        Path p = Path.of("target");
        assertThat(vetos.isBuildArtifact(p)).isTrue();
    }

    @Test
    void customSourceDirNamesProtectsBuildNamedPackage() {
        de.spraener.prjxp.common.config.ProjectDefinition def = mock(de.spraener.prjxp.common.config.ProjectDefinition.class);
        VetoContext ctx = mock(VetoContext.class);
        when(ctx.get()).thenReturn(def);
        when(def.getSourceDirNames()).thenReturn("sources");
        vetos = new StandardVetos(config, ctx);

        assertThat(vetos.isBuildArtifact(Path.of("sources/main/java/x/target/Foo.java"))).isFalse();
    }

    @Test
    void whiteListAllowsMatchingExtension() {
        de.spraener.prjxp.common.config.ProjectDefinition def = mock(de.spraener.prjxp.common.config.ProjectDefinition.class);
        VetoContext ctx = mock(VetoContext.class);
        when(ctx.get()).thenReturn(def);
        when(def.getChunoWhiteList()).thenReturn("java,vb");
        vetos = new StandardVetos(mock(PrjXPConfig.class), ctx);

        assertThat(vetos.notListedInWhiteList(Path.of("src/Main.vb"))).isFalse();
        assertThat(vetos.notListedInWhiteList(Path.of("src/Main.java"))).isFalse();
    }

    @Test
    void whiteListVetoesNonMatchingExtension() {
        de.spraener.prjxp.common.config.ProjectDefinition def = mock(de.spraener.prjxp.common.config.ProjectDefinition.class);
        VetoContext ctx = mock(VetoContext.class);
        when(ctx.get()).thenReturn(def);
        when(def.getChunoWhiteList()).thenReturn("java,vb");
        vetos = new StandardVetos(mock(PrjXPConfig.class), ctx);

        assertThat(vetos.notListedInWhiteList(Path.of("src/Main.ts"))).isTrue();
        assertThat(vetos.notListedInWhiteList(Path.of("src/Main.md"))).isTrue();
    }

    @Test
    void whiteListEmptyFallsBackToConfigActiveProject() {
        PrjXPConfig config = mock(PrjXPConfig.class);
        de.spraener.prjxp.common.config.ProjectDefinition fallbackDef = mock(de.spraener.prjxp.common.config.ProjectDefinition.class);
        VetoContext ctx = mock(VetoContext.class);
        when(ctx.get()).thenReturn(null);  // no context set
        when(config.getActiveProject()).thenReturn(Optional.of(fallbackDef));
        when(fallbackDef.getChunoWhiteList()).thenReturn("java,ts");
        vetos = new StandardVetos(config, ctx);

        assertThat(vetos.notListedInWhiteList(Path.of("src/Main.java"))).isFalse();
        assertThat(vetos.notListedInWhiteList(Path.of("src/Main.vb"))).isTrue();
    }

    @Test
    void whiteListNullInContextAndConfigDoesNotVeto() {
        PrjXPConfig config = mock(PrjXPConfig.class);
        VetoContext ctx = mock(VetoContext.class);
        when(ctx.get()).thenReturn(null);
        when(config.getActiveProject()).thenReturn(Optional.empty());
        vetos = new StandardVetos(config, ctx);

        assertThat(vetos.notListedInWhiteList(Path.of("src/Main.vb"))).isFalse();
    }

    @Test
    void whiteListEmptyStringDoesNotVeto() {
        de.spraener.prjxp.common.config.ProjectDefinition def = mock(de.spraener.prjxp.common.config.ProjectDefinition.class);
        VetoContext ctx = mock(VetoContext.class);
        when(ctx.get()).thenReturn(def);
        when(def.getChunoWhiteList()).thenReturn("");
        vetos = new StandardVetos(mock(PrjXPConfig.class), ctx);

        assertThat(vetos.notListedInWhiteList(Path.of("src/Main.vb"))).isFalse();
    }

    // ------------------------------------------------------------------ fileIsToLarge

    @Test
    void fileLargerThanMaxSizeIsVetoed() throws Exception {
        ReflectionTestUtils.setField(vetos, "maxSize", 10L);
        Path big = Files.createTempFile("veto", ".txt").toAbsolutePath();
        Files.writeString(big, "x".repeat(11));

        assertThat(vetos.fileIsToLarge(big)).isTrue();
    }

    @Test
    void fileWithinMaxSizeIsNotVetoed() throws Exception {
        ReflectionTestUtils.setField(vetos, "maxSize", 100L);
        Path small = Files.createTempFile("veto", ".txt").toAbsolutePath();
        Files.writeString(small, "tiny");

        assertThat(vetos.fileIsToLarge(small)).isFalse();
    }

    // ------------------------------------------------------------------ isImage

    @Test
    void imageExtensionsAreVetoed() {
        assertThat(vetos.isImage(Path.of("img.png"))).isTrue();
        assertThat(vetos.isImage(Path.of("img.jpg"))).isTrue();
        assertThat(vetos.isImage(Path.of("img.jpeg"))).isTrue();
        assertThat(vetos.isImage(Path.of("img.txt"))).isFalse();
    }
}
