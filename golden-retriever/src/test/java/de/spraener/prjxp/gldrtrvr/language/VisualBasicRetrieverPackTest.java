package de.spraener.prjxp.gldrtrvr.language;

import de.spraener.prjxp.gldrtrvr.code.visualbasic.VisualBasicRetriever;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class VisualBasicRetrieverPackTest {

    @Test
    void exposesLanguageMimeAndInjectedRetriever() {
        VisualBasicRetriever retriever = mock(VisualBasicRetriever.class);
        VisualBasicRetrieverPack pack = new VisualBasicRetrieverPack(retriever);

        assertThat(pack.language()).isEqualTo("visualbasic");
        assertThat(pack.mimeType()).isEqualTo(VisualBasicRetrieverPack.MIME_TYPE);
        assertThat(pack.mimeType()).isEqualTo("text/x-visual-basic-code");
        assertThat(pack.retriever()).isPresent().containsSame(retriever);
    }
}
