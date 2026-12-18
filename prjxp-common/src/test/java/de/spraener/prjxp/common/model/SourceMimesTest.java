package de.spraener.prjxp.common.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourceMimesTest {

    @Test
    void docMimesContainExactlyTheProseFormats() {
        assertThat(SourceMimes.DOC_MIMES)
                .containsExactlyInAnyOrder("text/markdown", "application/pdf", "text/plain");
    }

    @Test
    void docMimesAreImmutable() {
        assertThatThrownBy(() -> SourceMimes.DOC_MIMES.add("text/html"))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
