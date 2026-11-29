package de.spraener.prjxp.gldrtrvr.language;

import de.spraener.prjxp.gldrtrvr.code.java.JavaRetriever;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class JavaRetrieverPackTest {

    @Test
    void exposesLanguageMimeAndInjectedRetriever() {
        JavaRetriever retriever = mock(JavaRetriever.class);
        JavaRetrieverPack pack = new JavaRetrieverPack(retriever);

        assertThat(pack.language()).isEqualTo("java");
        assertThat(pack.mimeType()).isEqualTo(JavaRetrieverPack.MIME_TYPE);
        assertThat(pack.mimeType()).isEqualTo("text/x-java-code");
        assertThat(pack.retriever()).isPresent().containsSame(retriever);
    }
}
