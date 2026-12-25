package de.spraener.prjxp.chuno.veto;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class PathGlobsTest {
    private final PathGlobs globs = new PathGlobs();

    private static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    @Test
    void doubleStarMatchesAcrossSeparators() {
        assertThat(globs.anyMatches("target/**", Path.of("target/x/y/Foo.java"))).isTrue();
        assertThat(globs.anyMatches("BOLibrary/**/test/**", Path.of("BOLibrary/a/b/test/x.xml"))).isTrue();
        assertThat(globs.anyMatches("BOLibrary/**/test/**", Path.of("BOLibrary/a/b/main/x.xml"))).isFalse();
    }

    @Test
    void singleStarStaysWithinOneSegment() {
        assertThat(globs.anyMatches("src/*/Foo.java", Path.of("src/main/Foo.java"))).isTrue();
        assertThat(globs.anyMatches("src/*/Foo.java", Path.of("src/main/java/Foo.java"))).isFalse();
    }

    @Test
    void questionMarkMatchesOneCharacter() {
        assertThat(globs.anyMatches("src/Foo?.java", Path.of("src/Foo1.java"))).isTrue();
        assertThat(globs.anyMatches("src/Foo?.java", Path.of("src/Foo12.java"))).isFalse();
    }

    @Test
    void leadingSlashIsTolerated() {
        assertThat(globs.anyMatches("/target/generated-sources/**", Path.of("target/generated-sources/x/Foo.java")))
                .isTrue();
    }

    @Test
    void multiplePatternsAreOrCombined() {
        String csv = "docs/**,target/generated-sources/**";
        assertThat(globs.anyMatches(csv, Path.of("docs/a.md"))).isTrue();
        assertThat(globs.anyMatches(csv, Path.of("target/generated-sources/x/Foo.java"))).isTrue();
        assertThat(globs.anyMatches(csv, Path.of("src/Main.java"))).isFalse();
    }

    @Test
    void blankOrNullListMatchesNothing() {
        assertThat(globs.anyMatches("", Path.of("target/Foo.java"))).isFalse();
        assertThat(globs.anyMatches(null, Path.of("target/Foo.java"))).isFalse();
        assertThat(globs.anyMatches("  ,  ", Path.of("target/Foo.java"))).isFalse();
    }

    @Test
    void caseHandlingFollowsThePlatformFileSystem() {
        // Windows ignores case, Linux/macOS (per project convention) do not — same as the OS.
        boolean match = globs.anyMatches("target/generated-sources/**", Path.of("Target/Generated-Sources/x/Foo.java"));
        assertThat(match).isEqualTo(windows());
    }

    @Test
    void toRelativeSlashPathUsesForwardSlashes() {
        assertThat(PathGlobs.toRelativeSlashPath(Path.of("a/b/c.txt"))).isEqualTo("a/b/c.txt");
    }
}
