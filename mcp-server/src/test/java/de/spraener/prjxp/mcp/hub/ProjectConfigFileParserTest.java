package de.spraener.prjxp.mcp.hub;

import de.spraener.prjxp.common.config.ProjectDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Phase 03: {@link ProjectConfigFileParser} maps {@code <projectDir>/prjxp.yaml} onto a
 * {@link ProjectDefinition}; missing/empty/broken content always falls back to defaults.
 */
class ProjectConfigFileParserTest {

    @TempDir
    Path projectDir;

    private final ProjectConfigFileParser parser = new ProjectConfigFileParser();

    @Test
    void missingConfigFileYieldsAllDefaults() {
        ProjectDefinition def = parser.parse(projectDir, "alpha");

        assertThat(def.getName()).isEqualTo("alpha");
        assertThat(def.getRootDir()).isEqualTo(".");
        assertThat(def.getJsonlFile()).isEqualTo("px-chunks.jsonl");
        assertThat(def.getChunoWhiteList()).isEqualTo("java,ts");
        assertThat(def.getExcludeDirNames()).isEqualTo(ProjectDefinition.DEFAULT_EXCLUDE_DIR_NAMES);
        assertThat(def.getSourceDirNames()).isEqualTo(ProjectDefinition.DEFAULT_SOURCE_DIR_NAMES);
        assertThat(def.getTibedBatchSize()).isEqualTo(32);
    }

    @Test
    void emptyConfigFileYieldsAllDefaults() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "   \n");

        ProjectDefinition def = parser.parse(projectDir, "alpha");

        assertThat(def.getName()).isEqualTo("alpha");
        assertThat(def.getTibedBatchSize()).isEqualTo(32);
    }

    @Test
    void fullConfigFilePicksUpAllValues() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), """
                name: beta-from-yaml
                rootDir: /custom/root
                jsonlFile: custom-chunks.jsonl
                chunoWhiteList: python,go
                tibedBatchSize: 64
                """);

        ProjectDefinition def = parser.parse(projectDir, "beta");

        assertThat(def.getName()).isEqualTo("beta-from-yaml");
        assertThat(def.getRootDir()).isEqualTo("/custom/root");
        assertThat(def.getJsonlFile()).isEqualTo("custom-chunks.jsonl");
        assertThat(def.getChunoWhiteList()).isEqualTo("python,go");
        assertThat(def.getTibedBatchSize()).isEqualTo(64);
    }

    @Test
    void partialConfigFileKeepsDefaultsForMissingKeys() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "tibedBatchSize: 16\n");

        ProjectDefinition def = parser.parse(projectDir, "gamma");

        assertThat(def.getName()).isEqualTo("gamma");
        assertThat(def.getRootDir()).isEqualTo(".");
        assertThat(def.getJsonlFile()).isEqualTo("px-chunks.jsonl");
        assertThat(def.getChunoWhiteList()).isEqualTo("java,ts");
        assertThat(def.getTibedBatchSize()).isEqualTo(16);
    }

    @Test
    void blankValuesFallBackToDefaults() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), """
                name: ""
                rootDir: "   "
                tibedBatchSize: abc
                """);

        ProjectDefinition def = parser.parse(projectDir, "delta");

        assertThat(def.getName()).isEqualTo("delta");
        assertThat(def.getRootDir()).isEqualTo(".");
        assertThat(def.getTibedBatchSize()).isEqualTo(32);
    }

    @Test
    void quotedNumericStringBatchSizeIsParsed() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "tibedBatchSize: \"64\"\n");

        assertThat(parser.parse(projectDir, "delta").getTibedBatchSize()).isEqualTo(64);
    }

    @Test
    void nonMapContentYieldsDefaultsWithoutException() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "just a plain string\n");

        assertThatCode(() -> parser.parse(projectDir, "alpha")).doesNotThrowAnyException();
        ProjectDefinition def = parser.parse(projectDir, "alpha");

        assertThat(def.getName()).isEqualTo("alpha");
    }

    @Test
    void garbageContentYieldsDefaultsWithoutException() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "key: [1, 2\n");   // unclosed flow sequence

        assertThatCode(() -> parser.parse(projectDir, "alpha")).doesNotThrowAnyException();
        ProjectDefinition def = parser.parse(projectDir, "alpha");

        assertThat(def.getName()).isEqualTo("alpha");
        assertThat(def.getTibedBatchSize()).isEqualTo(32);
    }

    // ------------------------------------------------------------------ Phase 06: .yml fallback + markerFile

    @Test
    void ymlExtensionIsAcceptedWhenYamlMissing() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yml"), "tibedBatchSize: 16\n");

        ProjectDefinition def = parser.parse(projectDir, "alpha");

        assertThat(def.getName()).isEqualTo("alpha");
        assertThat(def.getTibedBatchSize()).isEqualTo(16);
    }

    @Test
    void yamlTakesPrecedenceOverYml() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "tibedBatchSize: 16\n");
        Files.writeString(projectDir.resolve("prjxp.yml"), "tibedBatchSize: 64\n");

        assertThat(parser.parse(projectDir, "alpha").getTibedBatchSize()).isEqualTo(16);
    }

    @Test
    void markerFileReturnsExistingMarkerYamlFirst() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "tibedBatchSize: 16\n");
        Files.writeString(projectDir.resolve("prjxp.yml"), "tibedBatchSize: 64\n");

        assertThat(parser.markerFile(projectDir)).contains(projectDir.resolve("prjxp.yaml"));
    }

    @Test
    void markerFileFallsBackToYml() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yml"), "tibedBatchSize: 16\n");

        assertThat(parser.markerFile(projectDir)).contains(projectDir.resolve("prjxp.yml"));
    }

    @Test
    void markerFileEmptyWhenNoMarkerPresent() {
        assertThat(parser.markerFile(projectDir)).isEmpty();
    }

    // ------------------------------------------------------------------ .prjxp-exclude

    @Test
    void isExcludedFalseWhenMarkerFileAbsent() {
        assertThat(parser.isExcluded(projectDir)).isFalse();
    }

    @Test
    void isExcludedTrueWhenMarkerFilePresent() throws Exception {
        Files.writeString(projectDir.resolve(".prjxp-exclude"), "");

        assertThat(parser.isExcluded(projectDir)).isTrue();
    }

    @Test
    void isExcludedTrueEvenWhenPrjxpYamlAlsoPresent() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "name: foo\n");
        Files.writeString(projectDir.resolve(".prjxp-exclude"), "");

        assertThat(parser.isExcluded(projectDir)).isTrue();
        assertThat(parser.markerFile(projectDir)).isPresent();   // orthogonal — exclusion wins in the registry
    }

    // ------------------------------------------------------------------ prompt

    @Test
    void singleLinePromptIsParsed() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "name: alpha\nprompt: \"Answer in German.\"\n");

        assertThat(parser.parse(projectDir, "alpha").getPrompt()).isEqualTo("Answer in German.");
    }

    @Test
    void multiLinePromptRoundTripsViaBlockScalar() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("alpha");
        def.setPrompt("line1\nline2");

        parser.save(projectDir, def);
        String file = Files.readString(projectDir.resolve("prjxp.yaml"));

        assertThat(file).contains("prompt: |");
        assertThat(parser.parse(projectDir, "alpha").getPrompt()).isEqualTo("line1\nline2");
    }

    @Test
    void envPlaceholderPromptRoundTrips() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("alpha");
        def.setPrompt("${MY_PROMPT_VAR}");

        parser.save(projectDir, def);
        String file = Files.readString(projectDir.resolve("prjxp.yaml"));

        assertThat(file).contains("\"${MY_PROMPT_VAR}\"");
        assertThat(parser.parse(projectDir, "alpha").getPrompt()).isEqualTo("${MY_PROMPT_VAR}");
    }

    @Test
    void nullPromptIsNotWritten() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("alpha");

        parser.save(projectDir, def);

        assertThat(Files.readString(projectDir.resolve("prjxp.yaml"))).doesNotContain("prompt");
    }

    @Test
    void trailingNewlinesAreNormalizedOnParse() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "name: alpha\nprompt: |\n  line1\n  line2\n\n");

        assertThat(parser.parse(projectDir, "alpha").getPrompt()).isEqualTo("line1\nline2");
    }

    // ------------------------------------------------------------------ fulltext

    @Test
    void fulltextTrueIsParsed() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "name: alpha\nfulltext: true\n");

        assertThat(parser.parse(projectDir, "alpha").isFulltext()).isTrue();
    }

    @Test
    void missingFulltextKeyDefaultsToFalse() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "name: alpha\n");

        assertThat(parser.parse(projectDir, "alpha").isFulltext()).isFalse();
    }

    @Test
    void saveWritesFulltextTrueOnlyWhenEnabled() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("alpha");
        def.setFulltext(true);

        parser.save(projectDir, def);

        assertThat(Files.readString(projectDir.resolve("prjxp.yaml"))).contains("fulltext: true");
    }

    @Test
    void saveOmitsFulltextWhenDisabled() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("alpha");

        parser.save(projectDir, def);

        assertThat(Files.readString(projectDir.resolve("prjxp.yaml"))).doesNotContain("fulltext");
    }

    @Test
    void fulltextRoundTrips() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("alpha");
        def.setFulltext(true);

        parser.save(projectDir, def);

        assertThat(parser.parse(projectDir, "alpha").isFulltext()).isTrue();
    }

    // ------------------------------------------------------------------ excludeDirNames

    @Test
    void configuredExcludeDirNamesIsPickedUp() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"),
                "name: alpha\nexcludeDirNames: node_modules,build-output\n");

        assertThat(parser.parse(projectDir, "alpha").getExcludeDirNames())
                .isEqualTo("node_modules,build-output");
    }

    @Test
    void missingExcludeDirNamesKeyYieldsDefault() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "name: alpha\n");

        assertThat(parser.parse(projectDir, "alpha").getExcludeDirNames())
                .isEqualTo(ProjectDefinition.DEFAULT_EXCLUDE_DIR_NAMES);
    }

    @Test
    void excludeDirNamesRoundTrips() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("alpha");
        def.setExcludeDirNames("node_modules,my-vendor");

        parser.save(projectDir, def);

        assertThat(parser.parse(projectDir, "alpha").getExcludeDirNames())
                .isEqualTo("node_modules,my-vendor");
    }

    // ------------------------------------------------------------------ sourceDirNames

    @Test
    void configuredSourceDirNamesIsPickedUp() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"),
                "name: alpha\nsourceDirNames: src,sources\n");

        assertThat(parser.parse(projectDir, "alpha").getSourceDirNames())
                .isEqualTo("src,sources");
    }

    @Test
    void missingSourceDirNamesKeyYieldsDefault() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "name: alpha\n");

        assertThat(parser.parse(projectDir, "alpha").getSourceDirNames())
                .isEqualTo(ProjectDefinition.DEFAULT_SOURCE_DIR_NAMES);
    }

    @Test
    void sourceDirNamesRoundTrips() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("alpha");
        def.setSourceDirNames("code");

        parser.save(projectDir, def);

        assertThat(parser.parse(projectDir, "alpha").getSourceDirNames())
                .isEqualTo("code");
    }

    // ------------------------------------------------------------------ path globs

    @Test
    void excludeAndSourcePathsRoundTrip() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("alpha");
        def.setExcludePaths("BOLibrary/**/test/**,BODefinition/data/**");
        def.setSourcePaths("target/generated-sources/**");

        parser.save(projectDir, def);

        ProjectDefinition parsed = parser.parse(projectDir, "alpha");
        assertThat(parsed.getExcludePaths()).isEqualTo("BOLibrary/**/test/**,BODefinition/data/**");
        assertThat(parsed.getSourcePaths()).isEqualTo("target/generated-sources/**");
    }

    @Test
    void missingPathGlobKeysYieldEmptyDefaults() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "name: alpha\n");

        ProjectDefinition parsed = parser.parse(projectDir, "alpha");
        assertThat(parsed.getExcludePaths()).isEmpty();
        assertThat(parsed.getSourcePaths()).isEmpty();
    }

    // ------------------------------------------------------------------ dependency embedding config

    @Test
    void dependencyConfigKeysAreParsed() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), """
                name: demo
                embedDependencies: true
                dependencyDepth: 3
                dependencyWhitelist: org.springframework,com.google
                mavenDependency: org.x:y:1
                """);

        ProjectDefinition def = parser.parse(projectDir, "demo");

        assertThat(def.isEmbedDependencies()).isTrue();
        assertThat(def.getDependencyDepth()).isEqualTo(3);
        assertThat(def.getDependencyWhitelist()).isEqualTo("org.springframework,com.google");
        assertThat(def.getMavenDependency()).isEqualTo("org.x:y:1");
    }

    @Test
    void missingDependencyKeysYieldDefaults() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "name: demo\n");

        ProjectDefinition def = parser.parse(projectDir, "demo");

        assertThat(def.isEmbedDependencies()).isFalse();
        assertThat(def.getDependencyDepth()).isEqualTo(2);
        assertThat(def.getDependencyWhitelist()).isEmpty();
        assertThat(def.getMavenDependency()).isNull();
    }

    @Test
    void saveOmitsDefaultDependencyValues() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("demo");
        def.setEmbedDependencies(true);
        def.setDependencyDepth(2);       // default — must be omitted
        def.setDependencyWhitelist("");  // default — must be omitted
        def.setMavenDependency("org.x:y:1");

        parser.save(projectDir, def);
        String file = Files.readString(projectDir.resolve("prjxp.yaml"));

        assertThat(file).contains("embedDependencies: true");
        // the GAV contains a colon, so escapeYamlValue quotes it
        assertThat(file).contains("mavenDependency: \"org.x:y:1\"");
        assertThat(file).doesNotContain("dependencyDepth");
        assertThat(file).doesNotContain("dependencyWhitelist");

        ProjectDefinition reparsed = parser.parse(projectDir, "demo");
        assertThat(reparsed.isEmbedDependencies()).isTrue();
        assertThat(reparsed.getDependencyDepth()).isEqualTo(2);
        assertThat(reparsed.getDependencyWhitelist()).isEmpty();
        assertThat(reparsed.getMavenDependency()).isEqualTo("org.x:y:1");
    }

    @Test
    void saveWritesNonDefaultDependencyValues() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("demo");
        def.setEmbedDependencies(true);
        def.setDependencyDepth(3);
        def.setDependencyWhitelist("org.x");

        parser.save(projectDir, def);
        String file = Files.readString(projectDir.resolve("prjxp.yaml"));

        assertThat(file).contains("embedDependencies: true");
        assertThat(file).contains("dependencyDepth: 3");
        assertThat(file).contains("dependencyWhitelist: org.x");

        ProjectDefinition reparsed = parser.parse(projectDir, "demo");
        assertThat(reparsed.isEmbedDependencies()).isTrue();
        assertThat(reparsed.getDependencyDepth()).isEqualTo(3);
        assertThat(reparsed.getDependencyWhitelist()).isEqualTo("org.x");
    }

    // ------------------------------------------------------------------ gitUrl (GitHub origin marker)

    @Test
    void gitUrlIsParsed() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"),
                "name: demo\ngitUrl: \"https://github.com/foo/bar\"\n");

        assertThat(parser.parse(projectDir, "demo").getGitUrl()).isEqualTo("https://github.com/foo/bar");
    }

    @Test
    void missingGitUrlKeyYieldsNull() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "name: demo\n");

        assertThat(parser.parse(projectDir, "demo").getGitUrl()).isNull();
    }

    @Test
    void saveWritesGitUrlQuotedAndRoundTrips() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("demo");
        def.setGitUrl("https://github.com/foo/bar");

        parser.save(projectDir, def);
        String file = Files.readString(projectDir.resolve("prjxp.yaml"));

        // the URL contains a colon, so escapeYamlValue quotes it
        assertThat(file).contains("gitUrl: \"https://github.com/foo/bar\"");
        assertThat(parser.parse(projectDir, "demo").getGitUrl()).isEqualTo("https://github.com/foo/bar");
    }

    @Test
    void saveOmitsGitUrlWhenNull() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("demo");

        parser.save(projectDir, def);

        assertThat(Files.readString(projectDir.resolve("prjxp.yaml"))).doesNotContain("gitUrl");
    }

    // ------------------------------------------------------------------ gitToken (encrypted PAT)

    @Test
    void gitTokenIsParsed() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"),
                "name: demo\ngitToken: \"v1:aa:bb:cc\"\n");

        assertThat(parser.parse(projectDir, "demo").getGitToken()).isEqualTo("v1:aa:bb:cc");
    }

    @Test
    void missingGitTokenKeyYieldsNull() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "name: demo\n");

        assertThat(parser.parse(projectDir, "demo").getGitToken()).isNull();
    }

    @Test
    void saveWritesGitTokenQuotedAndRoundTrips() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("demo");
        def.setGitToken("v1:aa:bb:cc");

        parser.save(projectDir, def);
        String file = Files.readString(projectDir.resolve("prjxp.yaml"));

        // the ciphertext contains colons, so escapeYamlValue quotes it
        assertThat(file).contains("gitToken: \"v1:aa:bb:cc\"");
        assertThat(parser.parse(projectDir, "demo").getGitToken()).isEqualTo("v1:aa:bb:cc");
    }

    @Test
    void saveOmitsGitTokenWhenNull() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("demo");

        parser.save(projectDir, def);

        assertThat(Files.readString(projectDir.resolve("prjxp.yaml"))).doesNotContain("gitToken");
    }

    // ------------------------------------------------------------------ embedding profile

    @Test
    void embeddingProfileIsParsed() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), """
                name: mathematik
                embeddingModel: text-embedding-bge-m3
                embeddingType: OPEN_AI
                embeddingApiBaseURL: http://host:1234/v1
                embeddingApiKey: ${MATHE_KEY}
                embeddingDimension: 1024
                embeddingTimeout: 180
                embeddingQueryPrompt: ""
                """);

        ProjectDefinition def = parser.parse(projectDir, "mathematik");

        assertThat(def.getEmbeddingModel()).isEqualTo("text-embedding-bge-m3");
        assertThat(def.getEmbeddingType()).isEqualTo("OPEN_AI");
        assertThat(def.getEmbeddingApiBaseURL()).isEqualTo("http://host:1234/v1");
        assertThat(def.getEmbeddingApiKey()).isEqualTo("${MATHE_KEY}");
        assertThat(def.getEmbeddingDimension()).isEqualTo(1024);
        assertThat(def.getEmbeddingTimeout()).isEqualTo(180);
        assertThat(def.getEmbeddingQueryPrompt()).isEmpty();
        assertThat(def.hasEmbeddingOverride()).isTrue();
    }

    @Test
    void missingEmbeddingBlockLeavesEveryFieldNull() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"), "name: plain\n");

        ProjectDefinition def = parser.parse(projectDir, "plain");

        assertThat(def.getEmbeddingModel()).isNull();
        assertThat(def.getEmbeddingType()).isNull();
        assertThat(def.getEmbeddingApiBaseURL()).isNull();
        assertThat(def.getEmbeddingApiKey()).isNull();
        assertThat(def.getEmbeddingDimension()).isNull();
        assertThat(def.getEmbeddingTimeout()).isNull();
        assertThat(def.getEmbeddingQueryPrompt()).isNull();
        assertThat(def.hasEmbeddingOverride()).isFalse();
    }

    @Test
    void embeddingProfileRoundTripsIncludingTheEmptyQueryPrompt() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("mathematik");
        def.setEmbeddingModel("text-embedding-bge-m3");
        def.setEmbeddingType("OPEN_AI");
        def.setEmbeddingApiBaseURL("http://host:1234/v1");
        def.setEmbeddingApiKey("${MATHE_KEY}");
        def.setEmbeddingDimension(1024);
        def.setEmbeddingTimeout(180);
        def.setEmbeddingQueryPrompt("");

        parser.save(projectDir, def);
        String file = Files.readString(projectDir.resolve("prjxp.yaml"));

        assertThat(file).contains("embeddingQueryPrompt: \"\"");
        ProjectDefinition reparsed = parser.parse(projectDir, "mathematik");
        assertThat(reparsed.getEmbeddingModel()).isEqualTo("text-embedding-bge-m3");
        assertThat(reparsed.getEmbeddingDimension()).isEqualTo(1024);
        assertThat(reparsed.getEmbeddingTimeout()).isEqualTo(180);
        assertThat(reparsed.getEmbeddingQueryPrompt()).isEmpty();
    }

    @Test
    void saveOmitsTheWholeEmbeddingBlockWhenNothingIsDeclared() throws Exception {
        ProjectDefinition def = new ProjectDefinition();
        def.setName("plain");

        parser.save(projectDir, def);
        String file = Files.readString(projectDir.resolve("prjxp.yaml"));

        assertThat(file).doesNotContain("embedding");
    }

    @Test
    void nonNumericEmbeddingDimensionIsIgnored() throws Exception {
        Files.writeString(projectDir.resolve("prjxp.yaml"),
                "name: demo\nembeddingDimension: abc\n");

        assertThat(parser.parse(projectDir, "demo").getEmbeddingDimension()).isNull();
    }
}
