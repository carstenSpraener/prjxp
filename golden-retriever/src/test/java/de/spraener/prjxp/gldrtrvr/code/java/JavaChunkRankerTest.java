package de.spraener.prjxp.gldrtrvr.code.java;

import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JavaChunkRankerTest {

    private final JavaChunkRanker ranker = new JavaChunkRanker();

    private static PxChunk sectionChunk(String section) {
        return PxChunk.create(c -> c.getMetadata().put("java_code_section", section));
    }

    @Test
    void supportsOnlyChunksWithJavaCodeSectionKey() {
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
    void ranksPackageInfoWithFour() {
        assertThat(ranker.rank(sectionChunk("packageInfo"))).isEqualTo(4.0);
    }

    @Test
    void ranksDependenciesInfoWithZero() {
        assertThat(ranker.rank(sectionChunk("dependenciesInfo"))).isEqualTo(0.0);
    }

    @Test
    void ranksImportsWithOne() {
        assertThat(ranker.rank(sectionChunk("imports"))).isEqualTo(1.0);
    }

    @Test
    void ranksUnlistedSectionsWithZero() {
        assertThat(ranker.rank(sectionChunk("constructor"))).isEqualTo(0.0);
        assertThat(ranker.rank(sectionChunk("enumConstants"))).isEqualTo(0.0);
        assertThat(ranker.rank(sectionChunk("rawFile"))).isEqualTo(0.0);
        assertThat(ranker.rank(sectionChunk("unknown"))).isEqualTo(0.0);
    }

    @Test
    void ranksMissingSectionWithZero() {
        assertThat(ranker.rank(PxChunk.create())).isEqualTo(0.0);
    }
}
