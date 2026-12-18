package de.spraener.prjxp.chuno.language;

import de.spraener.prjxp.common.code.java.JavaCodeSection;
import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Golden test for the Java half of the semantic-graph node selection: only
 * {@code classFrame} chunks are nodes, every other section is not. This pins the
 * behaviour that used to live as a hard-coded whitelist in tibed and now moved
 * into the pack.
 */
class JavaChunkerPackSemanticNodeTest {

    private static final String JAVA_MIME = "text/x-java-code";
    private static final String SECTION_KEY =
            PxChunk.metadataFieldKey(de.spraener.prjxp.chuno.code.java.JavaCodeChunker.MDKEY_CODESECTION);

    private final JavaChunkerPack pack = new JavaChunkerPack(null, null, null);

    private record Node(String id, String mime, Map<String, String> metadata) {}

    private static Node javaNode(String id, JavaCodeSection section) {
        return new Node(id, JAVA_MIME, Map.of(SECTION_KEY, section.getName()));
    }

    @Test
    void selectionIsExactlyTheClassFrames() {
        List<Node> fixture = List.of(
                javaNode("ClassA", JavaCodeSection.CLAZZ_FRAME),
                javaNode("ClassB", JavaCodeSection.CLAZZ_FRAME),
                javaNode("methodA", JavaCodeSection.METHOD),
                javaNode("ctorA", JavaCodeSection.CONSTRUCTOR),
                javaNode("importsA", JavaCodeSection.IMPORTS),
                javaNode("rawA", JavaCodeSection.RAW_FILE),
                new Node("tsClass", "text/x-typescript-code", Map.of()),
                new Node("doc", "text/markdown", Map.of()));

        Set<String> selected = fixture.stream()
                .filter(n -> pack.isSemanticGraphNode(n.mime(), n.metadata()))
                .map(Node::id)
                .collect(Collectors.toSet());

        assertThat(selected).containsExactlyInAnyOrder("ClassA", "ClassB");
    }

    @Test
    void wrongMimeOrEmptyMetadataIsNotANode() {
        assertThat(pack.isSemanticGraphNode("text/x-typescript-code",
                Map.of(SECTION_KEY, "classFrame"))).isFalse();
        assertThat(pack.isSemanticGraphNode(JAVA_MIME, Map.of())).isFalse();
    }
}
