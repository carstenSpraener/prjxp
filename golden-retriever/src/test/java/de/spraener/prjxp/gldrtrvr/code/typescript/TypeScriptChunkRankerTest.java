package de.spraener.prjxp.gldrtrvr.code.typescript;

import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TypeScriptChunkRankerTest {

    private final TypeScriptChunkRanker ranker = new TypeScriptChunkRanker();

    private static PxChunk sectionChunk(String section, String content) {
        return PxChunk.create(c -> {
            c.setContent(content);
            c.getMetadata().put("typescript_code_section", section);
        });
    }

    @Test
    void supportsOnlyChunksWithTypeScriptCodeSectionKey() {
        assertThat(ranker.supports(sectionChunk("method", "x"))).isTrue();
        assertThat(ranker.supports(PxChunk.create(c -> c.getMetadata().put("other_key", "x")))).isFalse();
        assertThat(ranker.supports(PxChunk.create())).isFalse();
    }

    @Test
    void ranksClassFrameWithZero() {
        assertThat(ranker.rank(sectionChunk("classFrame", "class Foo {}"))).isEqualTo(0.0);
    }

    @Test
    void ranksMethodByTenTimesContentLength() {
        assertThat(ranker.rank(sectionChunk("method", "abc"))).isEqualTo(30.0);
        assertThat(ranker.rank(sectionChunk("method", "a longer method body"))).isEqualTo(10.0 * "a longer method body".length());
    }

    @Test
    void ranksMethodDocWithFive() {
        assertThat(ranker.rank(sectionChunk("methodDoc", "doc"))).isEqualTo(5.0);
    }

    @Test
    void ranksDependenciesInfoWithZero() {
        assertThat(ranker.rank(sectionChunk("dependenciesInfo", "deps"))).isEqualTo(0.0);
    }

    @Test
    void ranksImportsWithZero() {
        assertThat(ranker.rank(sectionChunk("imports", "import x"))).isEqualTo(0.0);
    }

    @Test
    void ranksUnknownSectionWithZero() {
        assertThat(ranker.rank(sectionChunk("unknown", "x"))).isEqualTo(0.0);
    }

    @Test
    void ranksMissingSectionWithZero() {
        assertThat(ranker.rank(PxChunk.create(c -> c.setContent("x")))).isEqualTo(0.0);
    }
}
