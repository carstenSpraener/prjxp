package de.spraener.prjxp.brokertest.method;

import de.spraener.prjxp.common.annotations.ChunkNorrisComponent;
import de.spraener.prjxp.common.annotations.Chunker;
import de.spraener.prjxp.common.annotations.PostWalkChunker;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxFileType;

import java.io.File;
import java.util.stream.Stream;

/**
 * Test fixture discovered by the annotation scan of {@link de.spraener.prjxp.chuno.AnnotationBasedChunkerBrokerImpl}.
 * Lives in a dedicated package ({@code de.spraener.prjxp.brokertest.method}) that the production
 * {@code ChunkerFactory} (root package {@code de.spraener.prjxp.chuno}) never scans, so it cannot
 * leak into {@code @SpringBootTest} contexts.
 *
 * <p>The methods exercise every branch of the broker's method-signature validation:
 * valid {@code @Chunker}/{@code @PostWalkChunker} methods (registered) and deliberately invalid
 * ones (rejected), plus throwing variants for the invocation error paths.
 */
@ChunkNorrisComponent
public class MethodFixture {

    /** Valid {@code @Chunker}: one {@link File} param, {@code Stream} return. Matches .txt so tests can observe it. */
    @Chunker(fileTypes = {PxFileType.TXT})
    public Stream<PxChunk> validChunker(File f) {
        return Stream.of(PxChunk.create(c -> {
            c.setId("method-chunker");
            c.setMimeType("text/plain");
            c.setContent("from-valid-chunker");
        }));
    }

    /** Valid {@code @Chunker} whose body throws: exercises the wrapper's InvocationTargetException path. */
    @Chunker(fileTypes = {PxFileType.TXT})
    public Stream<PxChunk> throwingChunker(File f) {
        throw new IllegalStateException("chunker boom");
    }

    /** {@code @Chunker} but zero parameters: rejected by signature validation. */
    @Chunker
    public Stream<PxChunk> chunkerWrongParams() {
        return Stream.empty();
    }

    /** {@code @Chunker} with a {@link File} param but a non-{@code Stream} return: rejected. */
    @Chunker
    public int chunkerNotStream(File f) {
        return 0;
    }

    /** No {@code @Chunker} annotation at all: rejected by the wrapper's validity check. */
    public Stream<PxChunk> plainMethod(File f) {
        return Stream.empty();
    }

    /** Valid {@code @PostWalkChunker}: zero params, {@code Stream} return. */
    @PostWalkChunker
    public Stream<PxChunk> validPostWalk() {
        return Stream.of(PxChunk.create(c -> {
            c.setId("postwalk-chunker");
            c.setMimeType("text/plain");
            c.setContent("from-valid-postwalk");
        }));
    }

    /** Valid {@code @PostWalkChunker} whose body throws: exercises the wrapper's error path. */
    @PostWalkChunker
    public Stream<PxChunk> throwingPostWalk() {
        throw new IllegalStateException("postwalk boom");
    }

    /** {@code @PostWalkChunker} but one parameter: rejected by signature validation. */
    @PostWalkChunker
    public Stream<PxChunk> postWalkWithParam(File f) {
        return Stream.empty();
    }

    /** {@code @PostWalkChunker} with zero params but a non-{@code Stream} return: rejected. */
    @PostWalkChunker
    public int postWalkNotStream() {
        return 0;
    }
}
