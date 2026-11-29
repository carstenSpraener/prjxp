package de.spraener.prjxp.chuno;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;

import java.io.File;
import java.util.stream.Stream;

/**
 * Test-only SPI provider (registered via
 * {@code src/test/resources/META-INF/services/de.spraener.prjxp.chuno.ChunkerBroker}):
 * proves that {@link ChunkerFactory#initBrokerList()} picks up {@link ChunkerBroker}
 * implementations from the ServiceLoader.
 * <p>
 * It only matches the exotic {@code .spi-test} ending, so it never interferes with the
 * assertions of the other tests (which use .java/.ts/.vb/.md/.rst).
 */
public class SpiTestChunkerBroker implements ChunkerBroker {

    @Override
    public Stream<PxChunker> findPxChunkers(File f) {
        if (f.getName().endsWith(".spi-test")) {
            return Stream.of(new SpiMarkerChunker());
        }
        return Stream.of();
    }

    @Override
    public Stream<PxChunker> listPostWalkChunker() {
        return Stream.of();
    }

    /** Marker chunker so tests can assert the SPI broker actually contributed. */
    public static class SpiMarkerChunker implements PxChunker {
        @Override
        public Stream<PxChunk> chunk(File f) {
            return Stream.of();
        }

        @Override
        public boolean matches(File f) {
            return f.getName().endsWith(".spi-test");
        }
    }
}
