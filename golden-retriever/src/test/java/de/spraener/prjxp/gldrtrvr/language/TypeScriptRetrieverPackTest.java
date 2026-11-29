package de.spraener.prjxp.gldrtrvr.language;

import de.spraener.prjxp.gldrtrvr.code.typescript.TypeScriptRetriever;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class TypeScriptRetrieverPackTest {

    @Test
    void exposesLanguageMimeAndInjectedRetriever() {
        TypeScriptRetriever retriever = mock(TypeScriptRetriever.class);
        TypeScriptRetrieverPack pack = new TypeScriptRetrieverPack(retriever);

        assertThat(pack.language()).isEqualTo("typescript");
        assertThat(pack.mimeType()).isEqualTo(TypeScriptRetrieverPack.MIME_TYPE);
        assertThat(pack.mimeType()).isEqualTo("text/x-typescript-code");
        assertThat(pack.retriever()).isPresent().containsSame(retriever);
    }
}
