package de.spraener.prjxp.lpmathematics;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.reader.ReaderSupport;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Local-only check against the real corpus (the book lives outside the repo, so CI skips it).
 * It asserts the invariant that made {@code readFile} serve a mangled chapter: chunk ids must
 * partition each file, and the reader's own recombination must reproduce it byte-identically.
 */
class RealBookInvariantTest {

    private static final Path BOOK = Path.of(System.getProperty("user.home"), "Projekte", "Mathe", "ra");

    @Test
    void chunkIdsPartitionEveryChapter() throws Exception {
        assumeTrue(Files.isDirectory(BOOK), "book not present - local check only");

        List<Path> chapters;
        try (Stream<Path> walk = Files.walk(BOOK, 2)) {
            chapters = walk.filter(p -> p.toString().endsWith(".tex"))
                    .filter(p -> {
                        String s = p.toString();
                        return !s.contains("/slides/") && !s.contains("/figures/") && !s.contains("/wip/");
                    })
                    .toList();
        }
        assertThat(chapters).hasSizeGreaterThan(10);

        MathematicsChunker chunker = new MathematicsChunker();
        int total = 0;
        for (Path chapter : chapters) {
            List<PxChunk> chunks = chunker.chunk(chapter.toFile()).toList();
            total += chunks.size();
            String original = Files.readString(chapter, StandardCharsets.UTF_8);

            List<PxChunk> units = ReaderSupport.combineUnits(chunks);
            String viaReader = units.stream()
                    .map(PxChunk::getContent)
                    .filter(Objects::nonNull)
                    .collect(Collectors.joining());
            if (!viaReader.equals(original)) {
                int i = 0;
                while (i < Math.min(viaReader.length(), original.length())
                        && viaReader.charAt(i) == original.charAt(i)) {
                    i++;
                }
                int from = Math.max(0, i - 120);
                throw new AssertionError(chapter.getFileName() + ": first difference at offset " + i
                        + "\n  original: " + original.substring(from, Math.min(original.length(), i + 200))
                        + "\n  reader  : " + viaReader.substring(from, Math.min(viaReader.length(), i + 200)));
            }

            for (PxChunk chunk : chunks) {
                String head = chunk.getContent().stripLeading().split("\\R", 2)[0];
                if (head.matches("\\\\begin\\{(thm|theorem|defn|definition|lemma|prop|proposition"
                        + "|cor|corollary|example|exercise|remark)}.*")
                        && !head.contains("\\label{")) {
                    assertThat(chunk.getId())
                            .as("%s line %s: an unlabelled statement needs its own address, "
                                    + "not the previous statement's label", chapter.getFileName(),
                                    chunk.getFromLine())
                            .endsWith("@" + chunk.getFromLine());
                }
            }

            int coveredTo = 0;
            for (PxChunk unit : units) {
                assertThat(Integer.parseInt(unit.getFromLine()))
                        .as("%s: id '%s' overlaps or skips text", chapter.getFileName(), unit.getId())
                        .isEqualTo(coveredTo + 1);
                coveredTo = Integer.parseInt(unit.getToLine());
            }
            assertThat(coveredTo).as("%s: units cover the file", chapter.getFileName())
                    .isEqualTo(Integer.parseInt(chunks.get(chunks.size() - 1).getToLine()));
        }
        assertThat(total).isGreaterThan(1000);
    }
}
