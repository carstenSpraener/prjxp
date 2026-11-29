package de.spraener.prjxp.gldrtrvr.javadoc;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;

class JavdocGeneratedPostProcessorTest {

    private final JavdocGeneratedPostProcessor processor = new JavdocGeneratedPostProcessor();

    @Test
    void handlesEventWithoutException() {
        assertThatCode(() -> processor.javadocGenerated(new JavaDocGeneratedEvent("chunk-1", "some javadoc")))
                .doesNotThrowAnyException();
    }

    @Test
    void handlesNullValuesWithoutException() {
        assertThatCode(() -> processor.javadocGenerated(new JavaDocGeneratedEvent(null, null)))
                .doesNotThrowAnyException();
    }
}
