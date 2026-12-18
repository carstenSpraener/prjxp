package de.spraener.prjxp.lpvisualbasic;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VisualBasicCodeSectionTest {

    @Test
    void fromNameResolvesAllKnownNames() {
        assertThat(VisualBasicCodeSection.fromName("unknown")).isEqualTo(VisualBasicCodeSection.UNKNOWN);
        assertThat(VisualBasicCodeSection.fromName("imports")).isEqualTo(VisualBasicCodeSection.IMPORTS);
        assertThat(VisualBasicCodeSection.fromName("methodDoc")).isEqualTo(VisualBasicCodeSection.METHOD_DOC);
        assertThat(VisualBasicCodeSection.fromName("method")).isEqualTo(VisualBasicCodeSection.METHOD);
        assertThat(VisualBasicCodeSection.fromName("classFrame")).isEqualTo(VisualBasicCodeSection.CLASS_FRAME);
    }

    @Test
    void fromNameFallsBackToUnknownForNullOrUnregisteredNames() {
        assertThat(VisualBasicCodeSection.fromName(null)).isEqualTo(VisualBasicCodeSection.UNKNOWN);
        assertThat(VisualBasicCodeSection.fromName("nope")).isEqualTo(VisualBasicCodeSection.UNKNOWN);
    }

    @Test
    void getNameReturnsTheRegisteredName() {
        assertThat(VisualBasicCodeSection.METHOD.getName()).isEqualTo("method");
    }
}
