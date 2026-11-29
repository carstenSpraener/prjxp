package de.spraener.prjxp.chuno;

import de.spraener.prjxp.brokertest.classlevel.ClassLevelFixture;
import de.spraener.prjxp.brokertest.method.MethodFixture;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.context.ApplicationContext;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link AnnotationBasedChunkerBrokerImpl} verifying that after Phase 02,
 * code-chunkers (Java/TS/VB) are no longer discovered via annotation-scan,
 * while document-chunkers (Markdown/Text/PDF) still are.
 * The language-agnostic {@link FullTextChunker} is registered via the scan as well
 * (it matches every file; gating happens later in {@link ChunkProcess}).
 */
class AnnotationBasedChunkerBrokerImplTest {

    private static class TestableBroker extends AnnotationBasedChunkerBrokerImpl {
        protected TestableBroker(String rootPkg) {
            super(rootPkg);
        }
    }

    private TestableBroker broker() {
        TestableBroker broker = new TestableBroker("de.spraener.prjxp.chuno");
        ApplicationContext mockCtx = Mockito.mock(ApplicationContext.class);
        // Class-level @Chunker registration resolves the bean from the context
        Mockito.when(mockCtx.getBean(FullTextChunker.class)).thenReturn(new FullTextChunker());
        broker.setApplicationContext(mockCtx);
        return broker;
    }

    /** A broker scanning an arbitrary root package with a caller-supplied application context. */
    private TestableBroker broker(String rootPkg, ApplicationContext ctx) {
        TestableBroker broker = new TestableBroker(rootPkg);
        broker.setApplicationContext(ctx);
        return broker;
    }

    private static Method method(String name, Class<?>... params) throws Exception {
        return MethodFixture.class.getDeclaredMethod(name, params);
    }

    @Test
    void findPxChunkersForJavaFileContainsNoCodeChunkers() throws Exception {
        // Code-chunkers removed from annotation-scan; only the language-agnostic FullTextChunker matches
        TestableBroker broker = broker();

        Path temp = Files.createTempFile("test", ".java");
        try {
            var chunkers = broker.findPxChunkers(temp.toFile()).toList();
            assertThat(chunkers).isNotEmpty();
            assertThat(chunkers).allSatisfy(c -> assertThat(c).isInstanceOf(FullTextChunker.class));
        } finally {
            Files.delete(temp);
        }
    }

    @Test
    void findPxChunkersForMarkdownFileIsNotEmpty() throws Exception {
        // Document-chunkers (Markdown) still registered via annotation-scan
        TestableBroker broker = broker();

        Path temp = Files.createTempFile("test", ".md");
        try {
            var stream = broker.findPxChunkers(temp.toFile());
            assertThat(stream).isNotEmpty();
        } finally {
            Files.delete(temp);
        }
    }

    // ------------------------------------------------------------------ method-level discovery (isolated fixture package)

    @Test
    void methodChunkerIsDiscoveredAndMatchesOnlyItsFileTypes() throws Exception {
        ApplicationContext ctx = Mockito.mock(ApplicationContext.class);
        Mockito.when(ctx.getBean(MethodFixture.class)).thenReturn(new MethodFixture());
        TestableBroker broker = broker("de.spraener.prjxp.brokertest.method", ctx);

        // validChunker + throwingChunker both declare .txt -> both are registered and match
        List<PxChunker> txtChunkers = broker.findPxChunkers(new File("doc.txt")).toList();
        assertThat(txtChunkers).isNotEmpty();
        assertThat(txtChunkers).allSatisfy(c -> assertThat(c).isInstanceOf(AnnotationBasedChunkerBrokerImpl.PxChunkerMethodWrapper.class));

        // .java is not a declared file type -> nothing matches
        assertThat(broker.findPxChunkers(new File("doc.java"))).isEmpty();
    }

    @Test
    void postWalkChunkersAreDiscoveredAndNeverMatch() throws Exception {
        ApplicationContext ctx = Mockito.mock(ApplicationContext.class);
        Mockito.when(ctx.getBean(MethodFixture.class)).thenReturn(new MethodFixture());
        TestableBroker broker = broker("de.spraener.prjxp.brokertest.method", ctx);

        List<PxChunker> postWalk = broker.listPostWalkChunker().toList();
        // validPostWalk + throwingPostWalk are registered; the invalid ones are rejected
        assertThat(postWalk).hasSize(2);
        assertThat(postWalk).allSatisfy(c -> {
            assertThat(c).isInstanceOf(AnnotationBasedChunkerBrokerImpl.PxPostWalkChunkerMethodWrapper.class);
            assertThat(c.matches(new File("anything.txt"))).isFalse();
        });
    }

    @Test
    void beanLookupFailureForMethodChunkerPropagatesAsRuntimeException() {
        ApplicationContext ctx = Mockito.mock(ApplicationContext.class);
        Mockito.when(ctx.getBean(MethodFixture.class)).thenThrow(new RuntimeException("no bean"));
        TestableBroker broker = broker("de.spraener.prjxp.brokertest.method", ctx);

        assertThatThrownBy(() -> broker.findPxChunkers(new File("doc.txt")))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void beanLookupFailureForPostWalkChunkerPropagatesAsRuntimeException() {
        ApplicationContext ctx = Mockito.mock(ApplicationContext.class);
        Mockito.when(ctx.getBean(MethodFixture.class)).thenThrow(new RuntimeException("no bean"));
        TestableBroker broker = broker("de.spraener.prjxp.brokertest.method", ctx);

        assertThatThrownBy(() -> broker.listPostWalkChunker())
                .isInstanceOf(RuntimeException.class);
    }

    // ------------------------------------------------------------------ class-level discovery (isolated fixture package)

    @Test
    void classLevelBeanThatIsNotAChunkerPropagatesAsRuntimeException() {
        ApplicationContext ctx = Mockito.mock(ApplicationContext.class);
        // getBean is generic; doReturn bypasses the compile-time type so we can hand back a non-PxChunker
        Mockito.doReturn(new Object()).when(ctx).getBean(ClassLevelFixture.class);
        TestableBroker broker = broker("de.spraener.prjxp.brokertest.classlevel", ctx);

        assertThatThrownBy(() -> broker.findPxChunkers(new File("doc.txt")))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void missingClassLevelBeanFallsBackToNoArgConstructor() {
        ApplicationContext ctx = Mockito.mock(ApplicationContext.class);
        Mockito.when(ctx.getBean(ClassLevelFixture.class))
                .thenThrow(new NoSuchBeanDefinitionException(ClassLevelFixture.class));
        TestableBroker broker = broker("de.spraener.prjxp.brokertest.classlevel", ctx);

        List<PxChunker> chunkers = broker.findPxChunkers(new File("doc.txt")).toList();
        assertThat(chunkers).hasSize(1);
        assertThat(chunkers.get(0)).isInstanceOf(ClassLevelFixture.class);
    }

    @Test
    void classLevelBeanLookupThrowingGeneralExceptionPropagatesAsRuntimeException() {
        ApplicationContext ctx = Mockito.mock(ApplicationContext.class);
        Mockito.when(ctx.getBean(ClassLevelFixture.class)).thenThrow(new IllegalStateException("boom"));
        TestableBroker broker = broker("de.spraener.prjxp.brokertest.classlevel", ctx);

        assertThatThrownBy(() -> broker.findPxChunkers(new File("doc.txt")))
                .isInstanceOf(RuntimeException.class);
    }

    // ------------------------------------------------------------------ PxChunkerMethodWrapper (direct construction)

    @Test
    void chunkerWrapperRejectsMethodWithoutAnnotation() throws Exception {
        assertThatThrownBy(() -> new AnnotationBasedChunkerBrokerImpl.PxChunkerMethodWrapper(new MethodFixture(), method("plainMethod", File.class)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("@Chunker");
    }

    @Test
    void chunkerWrapperRejectsWrongParameterCount() throws Exception {
        assertThatThrownBy(() -> new AnnotationBasedChunkerBrokerImpl.PxChunkerMethodWrapper(new MethodFixture(), method("chunkerWrongParams")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("signature");
    }

    @Test
    void chunkerWrapperRejectsNonStreamReturnType() throws Exception {
        assertThatThrownBy(() -> new AnnotationBasedChunkerBrokerImpl.PxChunkerMethodWrapper(new MethodFixture(), method("chunkerNotStream", File.class)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("return type");
    }

    @Test
    void chunkerWrapperInvokesTheAnnotatedMethod() throws Exception {
        AnnotationBasedChunkerBrokerImpl.PxChunkerMethodWrapper wrapper =
                new AnnotationBasedChunkerBrokerImpl.PxChunkerMethodWrapper(new MethodFixture(), method("validChunker", File.class));

        List<PxChunk> chunks = wrapper.chunk(new File("doc.txt")).toList();
        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).getContent()).isEqualTo("from-valid-chunker");
    }

    @Test
    void chunkerWrapperWrapsInvocationTargetException() throws Exception {
        AnnotationBasedChunkerBrokerImpl.PxChunkerMethodWrapper wrapper =
                new AnnotationBasedChunkerBrokerImpl.PxChunkerMethodWrapper(new MethodFixture(), method("throwingChunker", File.class));

        assertThatThrownBy(() -> wrapper.chunk(new File("doc.txt")))
                .isInstanceOf(RuntimeException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void chunkerWrapperMatchesByDeclaredFileTypes() throws Exception {
        AnnotationBasedChunkerBrokerImpl.PxChunkerMethodWrapper wrapper =
                new AnnotationBasedChunkerBrokerImpl.PxChunkerMethodWrapper(new MethodFixture(), method("validChunker", File.class));

        assertThat(wrapper.matches(new File("doc.txt"))).isTrue();
        assertThat(wrapper.matches(new File("doc.java"))).isFalse();
    }

    // ------------------------------------------------------------------ PxPostWalkChunkerMethodWrapper (direct construction)

    @Test
    void postWalkWrapperRejectsMethodWithoutAnnotation() throws Exception {
        // validChunker carries @Chunker but not @PostWalkChunker
        assertThatThrownBy(() -> new AnnotationBasedChunkerBrokerImpl.PxPostWalkChunkerMethodWrapper(new MethodFixture(), method("validChunker", File.class)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("@PostWalkChunker");
    }

    @Test
    void postWalkWrapperRejectsWrongParameterCount() throws Exception {
        assertThatThrownBy(() -> new AnnotationBasedChunkerBrokerImpl.PxPostWalkChunkerMethodWrapper(new MethodFixture(), method("postWalkWithParam", File.class)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("signature");
    }

    @Test
    void postWalkWrapperRejectsNonStreamReturnType() throws Exception {
        assertThatThrownBy(() -> new AnnotationBasedChunkerBrokerImpl.PxPostWalkChunkerMethodWrapper(new MethodFixture(), method("postWalkNotStream")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("return type");
    }

    @Test
    void postWalkWrapperInvokesTheAnnotatedMethod() throws Exception {
        AnnotationBasedChunkerBrokerImpl.PxPostWalkChunkerMethodWrapper wrapper =
                new AnnotationBasedChunkerBrokerImpl.PxPostWalkChunkerMethodWrapper(new MethodFixture(), method("validPostWalk"));

        List<PxChunk> chunks = wrapper.chunk(null).toList();
        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).getContent()).isEqualTo("from-valid-postwalk");
    }

    @Test
    void postWalkWrapperWrapsInvocationTargetException() throws Exception {
        AnnotationBasedChunkerBrokerImpl.PxPostWalkChunkerMethodWrapper wrapper =
                new AnnotationBasedChunkerBrokerImpl.PxPostWalkChunkerMethodWrapper(new MethodFixture(), method("throwingPostWalk"));

        assertThatThrownBy(() -> wrapper.chunk(null))
                .isInstanceOf(RuntimeException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void postWalkWrapperNeverMatches() throws Exception {
        AnnotationBasedChunkerBrokerImpl.PxPostWalkChunkerMethodWrapper wrapper =
                new AnnotationBasedChunkerBrokerImpl.PxPostWalkChunkerMethodWrapper(new MethodFixture(), method("validPostWalk"));

        assertThat(wrapper.matches(new File("doc.txt"))).isFalse();
    }
}
