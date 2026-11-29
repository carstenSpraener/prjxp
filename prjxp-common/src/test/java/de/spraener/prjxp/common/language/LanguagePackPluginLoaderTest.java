package de.spraener.prjxp.common.language;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LanguagePackPluginLoaderTest {

    private static final List<String> GOOD_SOURCES =
            List.of("de/spraener/prjxp/pluginfix/good/GoodPackProvider.java");
    private static final String GOOD_PROVIDER = "de.spraener.prjxp.pluginfix.good.GoodPackProvider";

    @TempDir
    Path pluginDir;

    private Logger logger;
    private ListAppender<ILoggingEvent> logAppender;
    private final List<LanguagePackPluginLoader> loaders = new ArrayList<>();

    private LanguagePackPluginLoader loader(File directory) {
        return loader(directory, LanguagePackPluginLoader.defaultDelegation());
    }

    private LanguagePackPluginLoader loader(File directory, Predicate<String> parentFirst) {
        LanguagePackPluginLoader loader = new LanguagePackPluginLoader(directory, parentFirst);
        loaders.add(loader);
        return loader;
    }

    @BeforeEach
    void attachLogAppender() {
        logger = (Logger) org.slf4j.LoggerFactory.getLogger(LanguagePackPluginLoader.class);
        logAppender = new ListAppender<>();
        logAppender.start();
        logger.addAppender(logAppender);
    }

    @AfterEach
    void detachLogAppender() {
        loaders.forEach(LanguagePackPluginLoader::close);
        logger.detachAppender(logAppender);
    }

    @Test
    void missingDirectoryReturnsEmptyResult() {
        LanguagePackPluginLoader loader = loader(new File(pluginDir.toFile(), "does-not-exist"));

        assertThat(loader.loadAll()).isEmpty();
    }

    @Test
    void emptyDirectoryReturnsEmptyResult() {
        LanguagePackPluginLoader loader = loader(pluginDir.toFile());

        assertThat(loader.loadAll()).isEmpty();
    }

    @Test
    void loadsProvidersFromMultipleJars() throws IOException {
        PluginJarBuilder.build(pluginDir, "good", GOOD_SOURCES, GOOD_PROVIDER);
        PluginJarBuilder.build(pluginDir, "second",
                List.of("de/spraener/prjxp/pluginfix/second/SecondPackProvider.java"),
                "de.spraener.prjxp.pluginfix.second.SecondPackProvider");

        List<LanguagePack> packs = loader(pluginDir.toFile()).loadAll();

        assertThat(packs).hasSize(2);
        assertThat(packs).extracting(LanguagePack::language).containsExactlyInAnyOrder("goodlang", "secondlang");
    }

    @Test
    void brokenProviderDoesNotBlockOtherJars() throws IOException {
        PluginJarBuilder.build(pluginDir, "good", GOOD_SOURCES, GOOD_PROVIDER);
        PluginJarBuilder.build(pluginDir, "broken",
                List.of("de/spraener/prjxp/pluginfix/broken/BrokenPackProvider.java"),
                "de.spraener.prjxp.pluginfix.broken.BrokenPackProvider");

        List<LanguagePack> packs = loader(pluginDir.toFile()).loadAll();

        assertThat(packs).hasSize(1);
        assertThat(packs.get(0).language()).isEqualTo("goodlang");
        assertThat(logAppender.list)
                .anyMatch(e -> e.getLevel() == Level.ERROR && e.getFormattedMessage().contains("broken.jar"));
    }

    @Test
    void jarWithoutSpiFileLoadsNothingWithoutError() throws IOException {
        PluginJarBuilder.build(pluginDir, "second",
                List.of("de/spraener/prjxp/pluginfix/second/SecondPackProvider.java"));

        List<LanguagePack> packs = loader(pluginDir.toFile()).loadAll();

        assertThat(packs).isEmpty();
        assertThat(logAppender.list).noneMatch(e -> e.getLevel() == Level.ERROR);
    }

    @Test
    void corruptJarFileIsSkipped() throws IOException {
        Files.writeString(pluginDir.resolve("corrupt.jar"), "this is not a zip file");

        List<LanguagePack> packs = loader(pluginDir.toFile()).loadAll();

        assertThat(packs).isEmpty();
        assertThat(logAppender.list)
                .anyMatch(e -> e.getLevel() == Level.ERROR && e.getFormattedMessage().contains("corrupt.jar"));
    }

    @Test
    void loadedPackUsesHostLanguagePackIdentity() throws IOException {
        PluginJarBuilder.build(pluginDir, "good", GOOD_SOURCES, GOOD_PROVIDER);

        LanguagePack pack = loader(pluginDir.toFile()).loadAll().get(0);

        assertThat(pack).isInstanceOf(LanguagePack.class);
        assertThat(pack.getClass().getInterfaces()).contains(LanguagePack.class);
        assertThat(pack.getClass().getInterfaces()[0].getClassLoader())
                .isSameAs(LanguagePack.class.getClassLoader());
    }

    @Test
    void pxChunkRoundtripThroughClassLoaderBoundary() throws IOException {
        PluginJarBuilder.build(pluginDir, "good", GOOD_SOURCES, GOOD_PROVIDER);
        LanguagePack pack = loader(pluginDir.toFile()).loadAll().get(0);

        File sample = pluginDir.resolve("sample.good").toFile();
        Files.writeString(sample.toPath(), "whatever");

        PxChunker chunker = pack.findPxChunkers(sample).findFirst().orElseThrow();
        List<PxChunk> chunks = chunker.chunk(sample).toList();

        assertThat(chunks).hasSize(1);
        PxChunk chunk = chunks.get(0);
        assertThat(chunk.getClass()).isSameAs(PxChunk.class);
        // combine() sorts its argument — Stream.toList() is unmodifiable, so copy it
        PxChunk combined = PxChunk.combine(new java.util.ArrayList<>(chunks));
        assertThat(combined).isNotNull();
        assertThat(combined.getContent()).isEqualTo("hello from the plugin");
    }

    @Test
    void identityBreakIsDetectedAtLoadTime() throws IOException {
        PluginJarBuilder.build(pluginDir, "identity-break",
                List.of("de/spraener/prjxp/common/language/LanguagePack.java",
                        "de/spraener/prjxp/pluginfix/brokenidentity/BrokenIdentityProvider.java"),
                "de.spraener.prjxp.pluginfix.brokenidentity.BrokenIdentityProvider");

        // Simulated broken delegation: child-first for everything
        LanguagePackPluginLoader loader = loader(pluginDir.toFile(), name -> false);
        List<LanguagePack> packs = loader.loadAll();

        assertThat(packs).isEmpty();
        // The break can surface as a LinkageError (loader constraint violation) during
        // ServiceLoader discovery, or as a failed instanceof check — both must be
        // rejected at load time with an ERROR diagnostic naming the JAR.
        assertThat(logAppender.list)
                .anyMatch(e -> e.getLevel() == Level.ERROR && e.getFormattedMessage().contains("identity-break.jar"));
    }

    @Test
    void loadedPackExposesCodeGraphCapability() throws IOException {
        PluginJarBuilder.build(pluginDir, "good", GOOD_SOURCES, GOOD_PROVIDER);

        LanguagePack pack = loader(pluginDir.toFile()).loadAll().get(0);

        assertThat(pack.codeGraph()).isPresent();
    }

    @Test
    void graphContractViolationIsDetectedAtLoadTime() throws IOException {
        PluginJarBuilder.build(pluginDir, "graph-contract-violation",
                List.of("de/spraener/prjxp/pluginfix/graphviolation/GraphContractViolatingProvider.java"),
                "de.spraener.prjxp.pluginfix.graphviolation.GraphContractViolatingProvider");

        List<LanguagePack> packs = loader(pluginDir.toFile()).loadAll();

        assertThat(packs).isEmpty();
        assertThat(logAppender.list).anyMatch(e -> e.getLevel() == Level.ERROR
                && e.getFormattedMessage().contains("contract validation failed"));
    }

    @Test
    void codeGraphBuilderDefaultsBridgeToDeprecatedBeginRun() {
        boolean[] legacyCalled = {false};
        CodeGraphBuilder builder = new CodeGraphBuilder() {
            @Override public boolean matches(File f) { return true; }
            @Override public void beginRun() { legacyCalled[0] = true; }
            @Override public void process(File f) { }
            @Override public CodeGraph build() { return null; }
        };

        builder.beginRun(Path.of("/tmp"));

        assertThat(legacyCalled[0]).isTrue();
        assertThat(builder.weightedGraph()).isEmpty();

        // an implementation that does not override beginRun() gets the no-op default
        CodeGraphBuilder minimal = new CodeGraphBuilder() {
            @Override public boolean matches(File f) { return true; }
            @Override public void process(File f) { }
            @Override public CodeGraph build() { return null; }
        };
        assertThatCode(minimal::beginRun).doesNotThrowAnyException();
        assertThatCode(() -> minimal.beginRun(Path.of("/tmp"))).doesNotThrowAnyException();
    }

    @Test
    void contractViolationIsDetectedAtLoadTime() throws IOException {
        PluginJarBuilder.build(pluginDir, "contract-violation",
                List.of("de/spraener/prjxp/pluginfix/contractviolation/ContractViolatingProvider.java"),
                "de.spraener.prjxp.pluginfix.contractviolation.ContractViolatingProvider");

        List<LanguagePack> packs = loader(pluginDir.toFile()).loadAll();

        assertThat(packs).isEmpty();
        assertThat(logAppender.list)
                .anyMatch(e -> e.getLevel() == Level.ERROR && e.getFormattedMessage().contains("contract validation failed"));
    }

    @Test
    void loadAllIsIdempotent() throws IOException {
        PluginJarBuilder.build(pluginDir, "good", GOOD_SOURCES, GOOD_PROVIDER);

        LanguagePackPluginLoader loader = loader(pluginDir.toFile());
        List<LanguagePack> first = loader.loadAll();
        List<LanguagePack> second = loader.loadAll();

        assertThat(second).isSameAs(first);
        assertThat(loader.classLoaders()).hasSize(1);
    }

    @Test
    void closeIsIdempotent() throws IOException {
        PluginJarBuilder.build(pluginDir, "good", GOOD_SOURCES, GOOD_PROVIDER);

        LanguagePackPluginLoader loader = loader(pluginDir.toFile());
        loader.loadAll();
        assertThat(loader.classLoaders()).hasSize(1);

        loader.close();
        assertThat(loader.classLoaders()).isEmpty();
        assertThatCode(loader::close).doesNotThrowAnyException();
        Files.delete(pluginDir.resolve("good.jar"));
        assertThat(pluginDir.resolve("good.jar")).doesNotExist();
    }

    /* --- WP-1 Phase 04: close releases the class loaders' resources --- */

    @Test
    void closeReleasesAllPluginClassLoaders() throws IOException {
        PluginJarBuilder.build(pluginDir, "good", GOOD_SOURCES, GOOD_PROVIDER);

        LanguagePackPluginLoader loader = loader(pluginDir.toFile());
        loader.loadAll();
        LanguagePackPluginLoader.PluginClassLoader pluginCL =
                (LanguagePackPluginLoader.PluginClassLoader) loader.classLoaders().get(0);

        // probe with a class that is not in the jar: while the jar is open,
        // findClass reports a missing entry (ClassNotFoundException)
        assertThatThrownBy(() -> pluginCL.findClass("de.spraener.prjxp.pluginfix.good.DoesNotExist"))
                .isInstanceOf(ClassNotFoundException.class);

        loader.close();

        assertThat(loader.classLoaders()).isEmpty();
        // the JarFile behind the class loader is closed: the same probe now
        // fails with a zip error before the entry lookup
        assertThatThrownBy(() -> pluginCL.findClass("de.spraener.prjxp.pluginfix.good.DoesNotExist"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void closeErrorInOneLoaderDoesNotBlockOthers() throws IOException {
        PluginJarBuilder.build(pluginDir, "good", GOOD_SOURCES, GOOD_PROVIDER);
        PluginJarBuilder.build(pluginDir, "second",
                List.of("de/spraener/prjxp/pluginfix/second/SecondPackProvider.java"),
                "de.spraener.prjxp.pluginfix.second.SecondPackProvider");

        LanguagePackPluginLoader loader = loader(pluginDir.toFile());
        loader.loadAll();
        assertThat(loader.classLoaders()).hasSize(2);

        LanguagePackPluginLoader.PluginClassLoader real =
                (LanguagePackPluginLoader.PluginClassLoader) loader.classLoaders().get(0);
        File goodJar = pluginDir.resolve("good.jar").toFile();
        LanguagePackPluginLoader.PluginClassLoader failing =
                new LanguagePackPluginLoader.PluginClassLoader(goodJar, ClassLoader.getSystemClassLoader(),
                        LanguagePackPluginLoader.defaultDelegation()) {
                    @Override
                    public void close() throws IOException {
                        super.close();
                        throw new IOException("simulated close failure");
                    }
                };
        List<LanguagePackPluginLoader.PluginClassLoader> all = new ArrayList<>();
        for (ClassLoader cl : loader.classLoaders()) {
            all.add((LanguagePackPluginLoader.PluginClassLoader) cl);
        }
        all.add(failing);

        assertThatCode(() -> loader.closeClassLoaders(all)).doesNotThrowAnyException();

        // the healthy loader was still closed (zip error on the same probe)
        assertThatThrownBy(() -> real.findClass("de.spraener.prjxp.pluginfix.good.DoesNotExist"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(logAppender.list)
                .anyMatch(e -> e.getLevel() == Level.WARN
                        && e.getFormattedMessage().contains("simulated close failure"));
    }
}
