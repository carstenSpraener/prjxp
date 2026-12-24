package de.spraener.prjxp.lucene;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.util.LongOpenHashSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LuceneEmbeddingStoreStreamTest {

    @TempDir
    Path tempDir;

    private LuceneEmbeddingStore store;

    @BeforeEach
    void setUp() {
        store = new LuceneEmbeddingStore(tempDir.resolve("index"), 3);
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    @Test
    void streamVectorChunksEmitsEveryChunkInReaderOrder() throws IOException {
        addChunk("p", "one", "first.md", new float[]{1f, 0f, 0f});
        addChunk("p", "two", "second.md", new float[]{0f, 1f, 0f});
        addChunk("p", "three", "third.md", new float[]{0f, 0f, 1f});

        List<VectorChunk> streamed = collect();

        assertThat(streamed).extracting(VectorChunk::id).containsExactly("one", "two", "three");
        assertThat(streamed.get(0).vector()).containsExactly(1f, 0f, 0f);
        assertThat(streamed.get(0).content()).isEqualTo("content-one");
        assertThat(streamed.get(0).metadata()).containsEntry(PxChunk.PXCHUNK_FILE, "first.md");
        // readAllVectors delegates and must produce the same list
        assertThat(store.readAllVectors(null)).extracting(VectorChunk::id)
                .containsExactly("one", "two", "three");
    }

    @Test
    void streamVectorChunksRespectsFilter() throws IOException {
        addChunk("p", "one", "a.md", new float[]{1f, 0f, 0f});
        addChunk("q", "two", "b.md", new float[]{0f, 1f, 0f});
        addChunk("p", "three", "c.md", new float[]{0f, 0f, 1f});

        List<VectorChunk> streamed = new ArrayList<>();
        store.streamVectorChunks(new IsEqualTo(PxChunk.PXCHUNK_PROJECT, "p"), streamed::addAll);

        assertThat(streamed).extracting(VectorChunk::id).containsExactly("one", "three");

        List<VectorChunk> missing = new ArrayList<>();
        store.streamVectorChunks(new IsEqualTo(PxChunk.PXCHUNK_PROJECT, "missing"), missing::addAll);
        assertThat(missing).isEmpty();
    }

    @Test
    void streamVectorChunksRespectsDeletedDocuments() throws IOException {
        addChunk("p", "one", "a.md", new float[]{1f, 0f, 0f});
        addChunk("p", "two", "b.md", new float[]{0f, 1f, 0f});
        store.removeAll(new IsEqualTo(PxChunk.PXCHUNK_ID, "one"));

        assertThat(collect()).extracting(VectorChunk::id).containsExactly("two");
    }

    @Test
    void streamingEmitsBatchesOfAtMostBatchSize() throws IOException {
        int documents = ChunkStream.BATCH_SIZE + 100;
        List<Embedding> embeddings = new ArrayList<>(documents);
        List<TextSegment> segments = new ArrayList<>(documents);
        for (int i = 0; i < documents; i++) {
            embeddings.add(Embedding.from(new float[]{1f, 0f, 0f}));
            segments.add(TextSegment.from("content-" + i, metadata("p", "c" + i, "f" + i + ".md")));
        }
        store.addAllBatched(embeddings, segments);

        List<Integer> batchSizes = new ArrayList<>();
        store.streamVectorChunks(null, batch -> batchSizes.add(batch.size()));

        assertThat(batchSizes).hasSize(2);
        assertThat(batchSizes).allMatch(size -> size > 0 && size <= ChunkStream.BATCH_SIZE);
        assertThat(batchSizes.stream().mapToInt(Integer::intValue).sum()).isEqualTo(documents);
    }

    @Test
    void streamingSkipsDuplicateIdentity() throws IOException {
        // Two documents for the same (project, id, part): an index written before import-side
        // deduplication. The stream keeps the first and warns; readAllVectors collapses too.
        addChunk("p", "same", "/src/test/java/A.java", new float[]{1f, 0f, 0f});
        addChunk("p", "same", "/src/main/java/A.java", new float[]{0f, 1f, 0f});

        List<VectorChunk> streamed = collect();

        assertThat(streamed).hasSize(1);
        assertThat(streamed.get(0).metadata()).containsEntry(PxChunk.PXCHUNK_FILE, "/src/test/java/A.java");
    }

    @Test
    void readAllVectorsStillPrefersProductionPathOnDuplicates() throws IOException {
        addChunk("p", "same", "/src/test/java/A.java", new float[]{1f, 0f, 0f});
        addChunk("p", "same", "/src/main/java/A.java", new float[]{0f, 1f, 0f});

        List<VectorChunk> all = store.readAllVectors(null);

        assertThat(all).hasSize(1);
        assertThat(all.get(0).metadata()).containsEntry(PxChunk.PXCHUNK_FILE, "/src/main/java/A.java");
    }

    @Test
    void streamStoredChunksDeliversChunksWithoutVectors() throws IOException {
        addChunk("p", "one", "a.md", new float[]{1f, 0f, 0f});
        addChunk("p", "two", "b.md", new float[]{0f, 1f, 0f});

        List<VectorChunk> streamed = new ArrayList<>();
        store.streamStoredChunks(new IsEqualTo(PxChunk.PXCHUNK_PROJECT, "p"), streamed::addAll);

        assertThat(streamed).extracting(VectorChunk::id).containsExactly("one", "two");
        assertThat(streamed).allMatch(chunk -> chunk.vector() == null);
        assertThat(streamed.get(0).content()).isEqualTo("content-one");
        assertThat(streamed.get(0).metadata()).containsEntry(PxChunk.PXCHUNK_FILE, "a.md");
    }

    @Test
    void streamingReleasesSearcherWhenConsumerThrows() throws IOException {
        addChunk("p", "one", "a.md", new float[]{1f, 0f, 0f});

        assertThatThrownBy(() -> store.streamVectorChunks(null, batch -> {
            throw new IllegalStateException("consumer failed");
        })).isInstanceOf(IllegalStateException.class);

        // a released lease is re-acquirable: the store is usable afterwards
        assertThat(collect()).extracting(VectorChunk::id).containsExactly("one");
    }

    @Test
    void chunkStreamIdentityHashDistinguishesProjectIdAndPart() {
        long base = ChunkStream.identityHash("p", "a", 0);

        assertThat(ChunkStream.identityHash("p", "a", 0)).isEqualTo(base);
        assertThat(ChunkStream.identityHash("q", "a", 0)).isNotEqualTo(base);
        assertThat(ChunkStream.identityHash("p", "b", 0)).isNotEqualTo(base);
        assertThat(ChunkStream.identityHash("p", "a", 1)).isNotEqualTo(base);
    }

    @Test
    void longOpenHashSetRejectsDuplicatesAndGrows() {
        LongOpenHashSet set = new LongOpenHashSet(4);

        assertThat(set.add(42L)).isTrue();
        assertThat(set.add(42L)).isFalse();
        assertThat(set.contains(42L)).isTrue();
        assertThat(set.contains(-1L)).isFalse();

        for (long value = 0; value < 10_000; value++) {
            set.add(value);
        }
        assertThat(set.size()).isEqualTo(10_000);
        assertThat(set.contains(9_999L)).isTrue();
        assertThat(set.add(9_999L)).isFalse();
    }

    private List<VectorChunk> collect() throws IOException {
        List<VectorChunk> streamed = new ArrayList<>();
        store.streamVectorChunks(null, streamed::addAll);
        return streamed;
    }

    private void addChunk(String project, String id, String file, float[] vector) {
        Metadata metadata = metadata(project, id, file);
        store.add(Embedding.from(vector), TextSegment.from("content-" + id, metadata));
    }

    private static Metadata metadata(String project, String id, String file) {
        Metadata metadata = new Metadata();
        metadata.put(PxChunk.PXCHUNK_ID, id);
        metadata.put(PxChunk.PXCHUNK_PROJECT, project);
        metadata.put(PxChunk.PXCHUNK_PART, "0");
        metadata.put(PxChunk.PXCHUNK_FILE, file);
        metadata.put(PxChunk.PXCHUNK_MIME_TYPE, "text/markdown");
        return metadata;
    }
}
