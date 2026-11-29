package de.spraener.prjxp.chuno.docs.pdf;

import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.net.URL;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

class PdfChapterChunkerTest {
    @Test
    void chunkFachhKonzept() throws Exception {
        URL resource = getClass().getClassLoader().getResource("test-info.pdf");
        if (resource != null) {
            String fqFileName = new File(resource.toURI()).getAbsolutePath();
            PdfChapterChunker uut = new PdfChapterChunker();
            uut.chunk(new File(fqFileName)).forEach(
                    c -> {
                        System.out.printf(
                                "\n******************\nChunk[%d] Id=%s, File '%s', Page '%d', Chapter '%s': %s\n",
                                c.getPart(), c.getId(), c.getFile(),
                                PdfChapterChunker.ChunkAccess.getPage(c),
                                PdfChapterChunker.ChunkAccess.getChapter(c),
                                c.getContent().substring(0, Math.min(10, c.getContent().length()))
                        );
                        System.out.println("\n\n"+c.getContent()+"\n");
                    }

            );
        }
    }

    @TempDir
    File tempDir;

    @Test
    void chunkMultiPagePdfProducesChunksWithPdfMetadata() throws Exception {
        // 2 Seiten mit je ~1500 Zeichen => mehrere Segmente bei 600/50
        File pdf = TestPdfFactory.createPdf(
                tempDir,
                List.of(TestPdfFactory.longText(12, 12), TestPdfFactory.longText(12, 12)));

        List<PxChunk> chunks = new PdfChapterChunker().chunk(pdf).toList();

        assertThat(chunks).isNotEmpty();
        for (PxChunk chunk : chunks) {
            assertThat(chunk.getMimeType()).isEqualTo("application/pdf");
            assertThat(chunk.getFile()).isEqualTo(pdf.getName());
            assertThat(chunk.getContent()).isNotBlank();
            assertThat(chunk.getId()).isEqualTo(pdf.getAbsolutePath() + ".NONE");
            assertThat(chunk.getMetadata()).containsKey("file_name");
        }
        // Parts sind sequenziell nummeriert
        assertThat(chunks.get(0).getPart()).isZero();
        assertThat(chunks.get(chunks.size() - 1).getPart()).isEqualTo(chunks.size() - 1);
    }

    @Test
    void chunkAccessReadsAndWritesMetadata() {
        // Inner-Klasse ist instantiierbar (deckt den impliziten Konstruktor ab)
        PdfChapterChunker.ChunkAccess access = new PdfChapterChunker().new ChunkAccess();
        assertThat(access).isNotNull();

        PxChunk chunk = PxChunk.create(c -> c.setContent("content"));

        assertThat(PdfChapterChunker.ChunkAccess.getPage(chunk)).isNull();
        assertThat(PdfChapterChunker.ChunkAccess.getChapter(chunk)).isNull();

        PdfChapterChunker.ChunkAccess.setPage(chunk, "42");
        PdfChapterChunker.ChunkAccess.setChapter(chunk, "Kapitel 1");

        assertThat(PdfChapterChunker.ChunkAccess.getPage(chunk)).isEqualTo("42");
        assertThat(PdfChapterChunker.ChunkAccess.getChapter(chunk)).isEqualTo("Kapitel 1");
    }
}
