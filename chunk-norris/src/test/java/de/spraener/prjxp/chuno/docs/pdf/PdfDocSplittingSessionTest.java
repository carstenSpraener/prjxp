package de.spraener.prjxp.chuno.docs.pdf;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PdfDocSplittingSessionTest {

    @Test
    void gettersAndSettersRoundTrip() {
        PdfDocSplittingSession session = new PdfDocSplittingSession();
        session.setDocumentPath("/tmp/doc.pdf");
        session.setChapter("CH1");
        session.setPage(3);
        session.setLine(7);

        assertThat(session.getDocumentPath()).isEqualTo("/tmp/doc.pdf");
        assertThat(session.getChapter()).isEqualTo("CH1");
        assertThat(session.getPage()).isEqualTo(3);
        assertThat(session.getLine()).isEqualTo(7);
    }

    @Test
    void incrementChunkCountReturnsPreviousValue() {
        PdfDocSplittingSession session = new PdfDocSplittingSession();

        assertThat(session.getChunkCount()).isZero();
        assertThat(session.incrementChunkCount()).isZero();
        assertThat(session.incrementChunkCount()).isEqualTo(1);
        assertThat(session.incrementChunkCount()).isEqualTo(2);
        assertThat(session.getChunkCount()).isEqualTo(3);
    }
}
