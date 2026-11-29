package de.spraener.prjxp.gldrtrvr.javadoc;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JavaDocGeneratedEventTest {

    @Test
    void accessorsReturnComponents() {
        JavaDocGeneratedEvent evt = new JavaDocGeneratedEvent("chunk-1", "some javadoc");

        assertThat(evt.pxChunkID()).isEqualTo("chunk-1");
        assertThat(evt.javadoc()).isEqualTo("some javadoc");
    }

    @Test
    void equalsAndHashCodeFollowComponents() {
        JavaDocGeneratedEvent a = new JavaDocGeneratedEvent("chunk-1", "doc");
        JavaDocGeneratedEvent b = new JavaDocGeneratedEvent("chunk-1", "doc");
        JavaDocGeneratedEvent otherId = new JavaDocGeneratedEvent("chunk-2", "doc");
        JavaDocGeneratedEvent otherDoc = new JavaDocGeneratedEvent("chunk-1", "other doc");

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        assertThat(a).isNotEqualTo(otherId);
        assertThat(a).isNotEqualTo(otherDoc);
        assertThat(a).isNotEqualTo(null);
        assertThat(a).isNotEqualTo("not an event");
    }

    @Test
    void toStringContainsComponents() {
        JavaDocGeneratedEvent evt = new JavaDocGeneratedEvent("chunk-1", "doc");

        assertThat(evt.toString()).contains("chunk-1").contains("doc");
    }
}
