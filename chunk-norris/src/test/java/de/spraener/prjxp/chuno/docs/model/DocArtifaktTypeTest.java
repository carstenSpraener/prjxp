package de.spraener.prjxp.chuno.docs.model;

import org.junit.jupiter.api.Test;

import java.io.File;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link DocArtifaktType#fromFile(File)}.
 */
class DocArtifaktTypeTest {

    @Test
    void fromFileMapsKnownExtensions() {
        assertThat(DocArtifaktType.fromFile(new File("a.docx"))).isEqualTo(DocArtifaktType.WORD_DOCX);
        assertThat(DocArtifaktType.fromFile(new File("a.DOC"))).isEqualTo(DocArtifaktType.WORD_DOC);
        assertThat(DocArtifaktType.fromFile(new File("a.pdf"))).isEqualTo(DocArtifaktType.PDF);
        assertThat(DocArtifaktType.fromFile(new File("a.html"))).isEqualTo(DocArtifaktType.HTML);
        assertThat(DocArtifaktType.fromFile(new File("a.htm"))).isEqualTo(DocArtifaktType.HTML);
        assertThat(DocArtifaktType.fromFile(new File("a.txt"))).isEqualTo(DocArtifaktType.TEXT);
        assertThat(DocArtifaktType.fromFile(new File("a.text"))).isEqualTo(DocArtifaktType.TEXT);
        assertThat(DocArtifaktType.fromFile(new File("a.rtf"))).isEqualTo(DocArtifaktType.RTF);
        assertThat(DocArtifaktType.fromFile(new File("a.md"))).isEqualTo(DocArtifaktType.MARK_DOWN);
        assertThat(DocArtifaktType.fromFile(new File("a.png"))).isEqualTo(DocArtifaktType.PNG_IMG);
        assertThat(DocArtifaktType.fromFile(new File("a.jpg"))).isEqualTo(DocArtifaktType.JPG_IMG);
        assertThat(DocArtifaktType.fromFile(new File("a.jpeg"))).isEqualTo(DocArtifaktType.JPG_IMG);
        assertThat(DocArtifaktType.fromFile(new File("a.jsonl"))).isEqualTo(DocArtifaktType.JSONL);
    }

    @Test
    void fromFileIsCaseInsensitive() {
        assertThat(DocArtifaktType.fromFile(new File("a.PDF"))).isEqualTo(DocArtifaktType.PDF);
        assertThat(DocArtifaktType.fromFile(new File("a.Md"))).isEqualTo(DocArtifaktType.MARK_DOWN);
    }

    @Test
    void fromFileReturnsUnknownForUnmappedExtension() {
        assertThat(DocArtifaktType.fromFile(new File("a.xyz"))).isEqualTo(DocArtifaktType.UNKNOWN);
    }
}
