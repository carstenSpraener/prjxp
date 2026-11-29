package de.spraener.prjxp.gldrtrvr.chunks;

import de.spraener.prjxp.common.model.PxChunk;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TextSegment2PxChunkConverterTest {

    private static EmbeddingMatch<TextSegment> matchWithMetadata(Map<String, Object> metadata) {
        TextSegment segment = TextSegment.from("segment content", Metadata.from(metadata));
        return new EmbeddingMatch<>(0.9, "embedding-1", null, segment);
    }

    @Test
    void mapsIdContentAndSystemFields() {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("pxchunk_id", "chunk-1");
        metadata.put("pxchunk_mimeType", "text/x-java-code");
        metadata.put("pxchunk_file", "/src/Foo.java");
        metadata.put("pxchunk_part", 1);
        metadata.put("pxchunk_total", 2);
        metadata.put("pxchunk_size", 100);
        metadata.put("pxchunk_overlap", 10);
        metadata.put("pxchunk_fromLine", "1");
        metadata.put("pxchunk_toLine", "50");
        metadata.put("pxchunk_project", "projA");

        PxChunk chunk = TextSegment2PxChunkConverter.convert(matchWithMetadata(metadata));

        assertThat(chunk.getId()).isEqualTo("chunk-1");
        assertThat(chunk.getContent()).isEqualTo("segment content");
        assertThat(chunk.getMimeType()).isEqualTo("text/x-java-code");
        assertThat(chunk.getFile()).isEqualTo("/src/Foo.java");
        assertThat(chunk.getPart()).isEqualTo(1);
        assertThat(chunk.getTotal()).isEqualTo(2);
        assertThat(chunk.getSize()).isEqualTo(100);
        assertThat(chunk.getOverlap()).isEqualTo(10);
        assertThat(chunk.getFromLine()).isEqualTo("1");
        assertThat(chunk.getToLine()).isEqualTo("50");
        assertThat(chunk.getProject()).isEqualTo("projA");
    }

    @Test
    void mapsPrefixedMetadataIntoChunkMetadata() {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("pxchunk_id", "chunk-2");
        metadata.put("pxchunk_metadata.java_code_section", "method");
        metadata.put("pxchunk_metadata.custom", "value");

        PxChunk chunk = TextSegment2PxChunkConverter.convert(matchWithMetadata(metadata));

        assertThat(chunk.getMetadata())
                .containsEntry("java_code_section", "method")
                .containsEntry("custom", "value");
    }

    @Test
    void isInstantiable() {
        assertThat(new TextSegment2PxChunkConverter()).isNotNull();
    }

    @Test
    void missingPxchunkIdThrows() {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("pxchunk_mimeType", "text/x-java-code");

        assertThatThrownBy(() -> TextSegment2PxChunkConverter.convert(matchWithMetadata(metadata)))
                .isInstanceOf(NullPointerException.class);
    }
}
