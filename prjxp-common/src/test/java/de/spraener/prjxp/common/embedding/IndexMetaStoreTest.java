package de.spraener.prjxp.common.embedding;

import de.spraener.prjxp.common.model.IndexEmbeddingMeta;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class IndexMetaStoreTest {

    @TempDir
    Path tempDir;

    private IndexMetaStore store() {
        // The meta lives NEXT TO the index directory, like the semantic-graph sidecar.
        return new IndexMetaStore(tempDir.resolve("lucene-index"));
    }

    @Test
    void pathSitsNextToTheIndexDirectory() {
        assertThat(store().pathOf("alpha"))
                .isEqualTo(tempDir.resolve("index-meta-alpha.json"));
    }

    @Test
    void writeThenReadRoundTrips() {
        IndexMetaStore store = store();
        IndexEmbeddingMeta meta = new IndexEmbeddingMeta("text-embedding-bge-m3", 1024, 1646, "2026-12-11T06:46:13Z");

        store.write("mathematik", meta);

        assertThat(store.read("mathematik")).contains(meta);
        assertThat(Files.exists(tempDir.resolve("index-meta-mathematik.json"))).isTrue();
        assertThat(Files.exists(tempDir.resolve("index-meta-mathematik.json.tmp"))).isFalse();
    }

    @Test
    void missingMetaIsEmpty() {
        assertThat(store().read("unknown")).isEmpty();
    }

    @Test
    void brokenMetaIsEmptyAndNeverThrows() throws Exception {
        Files.writeString(tempDir.resolve("index-meta-broken.json"), "{not json");

        assertThat(store().read("broken")).isEmpty();
    }

    @Test
    void aRewriteReplacesThePreviousMeta() {
        IndexMetaStore store = store();
        store.write("p", new IndexEmbeddingMeta("old-model", 1024, 10, "t1"));
        store.write("p", new IndexEmbeddingMeta("new-model", 1024, 20, "t2"));

        assertThat(store.read("p")).map(IndexEmbeddingMeta::model).contains("new-model");
        assertThat(store.read("p")).map(IndexEmbeddingMeta::chunkCount).contains(20);
    }

    @Test
    void deleteRemovesTheMeta() {
        IndexMetaStore store = store();
        store.write("p", new IndexEmbeddingMeta("m", 3, 1, "t"));

        store.delete("p");

        assertThat(store.read("p")).isEmpty();
    }

    @Test
    void projectsDoNotShareTheirMeta() {
        IndexMetaStore store = store();
        store.write("a", new IndexEmbeddingMeta("model-a", 3, 1, "t"));

        assertThat(store.read("b")).isEmpty();
    }
}
