package de.spraener.prjxp.gldrtrvr.code.visualbasic;

import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VisualBasicChunkRankerTest {

    private final VisualBasicChunkRanker ranker = new VisualBasicChunkRanker();

    private static PxChunk sectionChunk(String section) {
        return PxChunk.create(c -> c.getMetadata().put("visualbasic_code_section", section));
    }

    @Test
    void supportsOnlyChunksWithVisualBasicCodeSectionKey() {
        assertThat(ranker.supports(sectionChunk("method"))).isTrue();
        assertThat(ranker.supports(PxChunk.create(c -> c.getMetadata().put("other_key", "x")))).isFalse();
        assertThat(ranker.supports(PxChunk.create())).isFalse();
    }

    @Test
    void ranksClassFrameWithTwo() {
        assertThat(ranker.rank(sectionChunk("classFrame"))).isEqualTo(2.0);
    }

    @Test
    void ranksMethodAndMethodDocWithFive() {
        assertThat(ranker.rank(sectionChunk("method"))).isEqualTo(5.0);
        assertThat(ranker.rank(sectionChunk("methodDoc"))).isEqualTo(5.0);
    }

    @Test
    void ranksImportsWithOne() {
        assertThat(ranker.rank(sectionChunk("imports"))).isEqualTo(1.0);
    }

    @Test
    void ranksUnknownSectionWithPointOne() {
        assertThat(ranker.rank(sectionChunk("unknown"))).isEqualTo(0.1);
    }

    @Test
    void ranksMissingSectionWithPointOne() {
        assertThat(ranker.rank(PxChunk.create())).isEqualTo(0.1);
    }
}
