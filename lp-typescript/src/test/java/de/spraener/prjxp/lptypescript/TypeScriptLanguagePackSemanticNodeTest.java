package de.spraener.prjxp.lptypescript;

import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The TypeScript pack contributes only {@code classFrame} chunks as semantic-graph
 * nodes — the same selection the host used to hard-code.
 */
class TypeScriptLanguagePackSemanticNodeTest {

    private static final String TS_MIME = TypeScriptCodeChunker.TYPESCRIPT_CODE_MIME_TYPE;
    private static final String SECTION_KEY =
            PxChunk.metadataFieldKey(TypeScriptCodeChunker.MDKEY_CODESECTION);

    private final TypeScriptLanguagePack pack = new TypeScriptLanguagePack();

    private record Node(String id, String mime, Map<String, String> metadata) {}

    private static Node tsNode(String id, TypeScriptCodeSection section) {
        return new Node(id, TS_MIME, Map.of(SECTION_KEY, section.getName()));
    }

    @Test
    void selectionIsExactlyTheClassFrames() {
        List<Node> fixture = List.of(
                tsNode("ClassA", TypeScriptCodeSection.CLASS_FRAME),
                tsNode("methodA", TypeScriptCodeSection.METHOD),
                tsNode("importsA", TypeScriptCodeSection.IMPORTS),
                tsNode("rawA", TypeScriptCodeSection.UNKNOWN));

        Set<String> selected = fixture.stream()
                .filter(n -> pack.isSemanticGraphNode(n.mime(), n.metadata()))
                .map(Node::id)
                .collect(Collectors.toSet());

        assertThat(selected).containsExactly("ClassA");
    }

    @Test
    void wrongMimeOrEmptyMetadataIsNotANode() {
        assertThat(pack.isSemanticGraphNode("text/x-java-code",
                Map.of(SECTION_KEY, "classFrame"))).isFalse();
        assertThat(pack.isSemanticGraphNode(TS_MIME, Map.of())).isFalse();
    }
}
