package de.spraener.prjxp.gldrtrvr.md;

import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MarkdownChunkRankerTest {

    private final MarkdownChunkRanker ranker = new MarkdownChunkRanker();

    @Test
    void supportsOnlyChunksWithSectionNumberKey() {
        assertThat(ranker.supports(PxChunk.create(c -> c.getMetadata().put("section_number", "3")))).isTrue();
        assertThat(ranker.supports(PxChunk.create(c -> c.getMetadata().put("other_key", "x")))).isFalse();
        assertThat(ranker.supports(PxChunk.create())).isFalse();
    }

    @Test
    void ranksByContentLength() {
        PxChunk chunk = PxChunk.create(c -> {
            c.setContent("hallo welt");
            c.getMetadata().put("section_number", "1");
        });

        assertThat(ranker.rank(chunk)).isEqualTo(10.0);
    }

    @Test
    void ranksEmptyContentWithZero() {
        PxChunk chunk = PxChunk.create(c -> {
            c.setContent("");
            c.getMetadata().put("section_number", "1");
        });

        assertThat(ranker.rank(chunk)).isEqualTo(0.0);
    }
}
