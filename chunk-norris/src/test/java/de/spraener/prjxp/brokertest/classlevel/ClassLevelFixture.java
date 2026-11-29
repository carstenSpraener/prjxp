package de.spraener.prjxp.brokertest.classlevel;

import de.spraener.prjxp.common.annotations.ChunkNorrisComponent;
import de.spraener.prjxp.common.annotations.Chunker;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;

import java.io.File;
import java.util.stream.Stream;

/**
 * Test fixture for the class-level {@code @Chunker} registration path of
 * {@link de.spraener.prjxp.chuno.AnnotationBasedChunkerBrokerImpl#createByClazz}.
 *
 * <p>It is a {@link PxChunker} implementation annotated with {@code @Chunker} at the class level
 * and exposes a public no-arg constructor (required for the {@code NoSuchBeanDefinitionException}
 * fallback that instantiates the class directly). Like {@code MethodFixture} it lives in a
 * dedicated package the production {@code ChunkerFactory} never scans.
 */
@ChunkNorrisComponent
@Chunker
public class ClassLevelFixture implements PxChunker {

    public ClassLevelFixture() {
    }

    @Override
    public Stream<PxChunk> chunk(File f) {
        return Stream.of(PxChunk.create(c -> {
            c.setId("class-level-chunker");
            c.setMimeType("text/plain");
            c.setContent("from-class-level");
        }));
    }

    @Override
    public boolean matches(File f) {
        return true;
    }
}
