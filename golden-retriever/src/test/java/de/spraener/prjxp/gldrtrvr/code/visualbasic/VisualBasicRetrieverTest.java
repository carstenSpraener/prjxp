package de.spraener.prjxp.gldrtrvr.code.visualbasic;

import de.spraener.prjxp.common.config.GraphRerankConfig;
import de.spraener.prjxp.common.config.PrjXPEmbeddingStoreReference;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.ScoredChunk;
import de.spraener.prjxp.common.store.PxChunkDao;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import de.spraener.prjxp.gldrtrvr.chunks.ChunkRankingStrategy;
import de.spraener.prjxp.gldrtrvr.chunks.ChunkRankingService;
import de.spraener.prjxp.common.retrieval.SearchParams;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class VisualBasicRetrieverTest {
    private InMemoryChunkDao chunkDao;
    private VisualBasicRetriever retriever;
    private SearchParams sp = new SearchParams(20, 0.85);

    @BeforeEach
    void setUp() {
        chunkDao = new InMemoryChunkDao();
        PxChunkDaoProvider chunkDaoProvider = new PxChunkDaoProvider(List.of(chunkDao));
        retriever = new VisualBasicRetriever(chunkDaoProvider, new ChunkRankingService(List.of(new ChunkRankingStrategy() {
            @Override
            public boolean supports(PxChunk chunk) {
                return true;
            }

            @Override
            public double rank(PxChunk chunk) {
                return 1.0;
            }
        }), new GraphRerankConfig()));
    }

    @Test
    void replacesMethodSignatureInFrameAndPlacesDocBeforeMethod() {
        PxChunk frame = chunk("Example.Example", null, "classFrame", """
                Public Module Example
                    Public Function Hello(name As String) As String
                    End Function
                End Module
                """);
        PxChunk method = chunk("Example.Example.Hello", "Example.Example", "method", """
                    Public Function Hello(name As String) As String
                        Return "Hallo " & name
                    End Function
                """);
        PxChunk doc = chunk("Example.Example.Hello.doc", "Example.Example.Hello", "methodDoc", """
                    ' Says hello to the given name.
                """);
        chunkDao.add(frame, method, doc);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(method, 1.0)), sp).toString();

        assertThat(prompt)
                .contains("```vb")
                .contains("Public Module Example")
                .contains("' Says hello to the given name.")
                .contains("Return \"Hallo \" & name");
        assertThat(prompt.indexOf("' Says hello to the given name."))
                .isLessThan(prompt.indexOf("Public Function Hello(name As String) As String"));
    }

    @Test
    void replacesOnlyTheMatchingOverloadSignature() {
        PxChunk frame = chunk("Example.Example", null, "classFrame", """
                Public Module Example
                    Public Function Hello(name As String) As String
                    End Function
                    Public Function Hello(number As Integer) As String
                    End Function
                End Module
                """);
        PxChunk method = chunk("Example.Example.Hello.overload2", "Example.Example", "method", """
                    Public Function Hello(number As Integer) As String
                        Return number.ToString()
                    End Function
                """);
        chunkDao.add(frame, method);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(method, 1.0)), sp).toString();

        assertThat(prompt)
                .contains("Public Function Hello(name As String) As String")
                .contains("Return number.ToString()");
        assertThat(prompt)
                .doesNotContain("Public Function Hello(number As Integer) As String\n    End Function");
    }

    @Test
    void combinesMultipartMethodViaDao() {
        PxChunk frame = chunk("Example.Example", null, "classFrame", """
                Public Module Example
                    Public Sub LongWork()
                    End Sub
                End Module
                """);
        PxChunk part0 = chunk("Example.Example.LongWork", "Example.Example", "method", """
                    Public Sub LongWork()
                        Dim value As String = "A"
                """);
        part0.setPart(0);
        part0.setTotal(2);
        part0.setOverlap(0);
        PxChunk part1 = chunk("Example.Example.LongWork", "Example.Example", "method", """
                        value = value & "B"
                    End Sub
                """);
        part1.setPart(1);
        part1.setTotal(2);
        part1.setOverlap(0);
        chunkDao.add(frame, part0, part1);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(part0, 1.0)), sp).toString();

        assertThat(prompt)
                .contains("Dim value As String = \"A\"")
                .contains("value = value & \"B\"");
    }

    @Test
    void appendsMethodAsSeparateContextWhenFrameIsMissing() {
        PxChunk method = chunk("Example.Example.Orphan", "Example.Example", "method", """
                    Public Sub Orphan()
                        Console.WriteLine("orphan")
                    End Sub
                """);
        chunkDao.add(method);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(method, 1.0)), sp).toString();

        assertThat(prompt)
                .contains("## VisualBasic-Methode Example.Example.Orphan")
                .contains("Console.WriteLine(\"orphan\")");
    }

    @Test
    void putsImportsBeforeMatchingFrame() {
        PxChunk imports = chunk("Example.imports", "Example", "imports", """
                Imports System.Collections.Generic
                """);
        PxChunk frame = chunk("Example.Example", null, "classFrame", """
                Public Module Example
                    Public Sub Work()
                    End Sub
                End Module
                """);
        chunkDao.add(imports, frame);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(frame, 1.0), new ScoredChunk(imports, 1.0)), sp).toString();

        assertThat(prompt.indexOf("Imports System.Collections.Generic"))
                .isLessThan(prompt.indexOf("Public Module Example"));
    }

    // ---- empty / error paths of buildPromptForFindings ----

    @Test
    void buildPromptForFindingsWithEmptyFindingsReturnsEmptyPrompt() {
        assertThat(retriever.buildPromptForFindings("default", List.of(), sp).toString()).isEmpty();
    }

    @Test
    void buildPromptForFindingsFiltersOutNonVisualBasicChunks() {
        PxChunk nonVb = PxChunk.create(
                c -> c.setId("plain.txt"),
                c -> c.setContent("some text"),
                c -> c.setTotal(1));
        // a null chunk must be filtered out, too (defensive branch of isVisualBasicChunk)
        List<ScoredChunk> findings = new ArrayList<>(List.of(new ScoredChunk(nonVb, 1.0), new ScoredChunk(null, 1.0)));

        assertThat(retriever.buildPromptForFindings("default", findings, sp).toString()).isEmpty();
    }

    // ---- retrieveSearchHits ----

    @Test
    void retrieveSearchHitsReturnsEmptyListForEmptyFindings() {
        assertThat(retriever.retrieveSearchHits("default", List.of())).isEmpty();
    }

    @Test
    void retrieveSearchHitsReturnsHitsForVisualBasicChunks() {
        PxChunk method = chunk("Example.Example.Orphan", "Example.Example", "method", """
                Public Sub Orphan()
                    Console.WriteLine("orphan")
                End Sub
                """);
        chunkDao.add(method);

        var hits = retriever.retrieveSearchHits("default", List.of(new ScoredChunk(method, 1.0)));

        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).chunkId()).isEqualTo("Example.Example.Orphan");
        assertThat(hits.get(0).source()).contains("Console.WriteLine(\"orphan\")");
    }

    // ---- combineScoredChunksByID: multi-part reassembly ----

    @Test
    void multiPartChunkMissingFromDaoIsSkippedWithWarning() {
        PxChunk part0 = chunk("Example.Example.LongWork", "Example.Example", "method", """
                Public Sub LongWork()
                    Dim value As String = "A"
                """);
        part0.setTotal(2);   // total=2 > 1 finding, but the DAO holds nothing -> combine fails

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(part0, 1.0)), sp).toString();

        assertThat(prompt).isEmpty();   // the unresolvable chunk is dropped, not rendered
    }

    // ---- modifyPromptByChunk: the remaining section branches ----

    @Test
    void nonVisualBasicChunkInTreeContributesNothing() {
        // a VB method whose parent (loaded from the DAO) is a non-VB chunk: the parent
        // becomes the tree root and must be skipped by modifyPromptByChunk
        PxChunk foreignParent = PxChunk.create(
                c -> c.setId("foreign.parent"),
                c -> c.setContent("FOREIGN-CONTENT"),
                c -> c.setPart(0),
                c -> c.setTotal(1));
        PxChunk method = chunk("Example.Example.Orphan", "foreign.parent", "method", """
                Public Sub Orphan()
                    Console.WriteLine("orphan")
                End Sub
                """);
        chunkDao.add(foreignParent, method);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(method, 1.0)), sp).toString();

        assertThat(prompt).doesNotContain("FOREIGN-CONTENT");
        assertThat(prompt).contains("Console.WriteLine(\"orphan\")");
    }

    @Test
    void unknownSectionContributesNothing() {
        PxChunk weird = chunk("Example.Example.Weird", null, "weirdSection", "WEIRD-CONTENT");
        chunkDao.add(weird);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(weird, 1.0)), sp).toString();

        assertThat(prompt).isEmpty();   // default case: no modification
    }

    // ---- addMethodDoc ----

    @Test
    void methodDocIsInsertedBeforeSignatureFoundInFrame() {
        PxChunk frame = chunk("Example.Example", null, "classFrame", """
                Public Module Example
                    Public Function Hello(name As String) As String
                    End Function
                End Module
                """);
        // the doc points at the frame; the frame's first signature line is the anchor
        PxChunk doc = chunk("Example.Example.doc", "Example.Example", "methodDoc", """
                ' Says hello to the given name.
                """);
        chunkDao.add(frame, doc);

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(frame, 1.0), new ScoredChunk(doc, 1.0)), sp).toString();

        assertThat(prompt).contains("' Says hello to the given name.");
        assertThat(prompt.indexOf("' Says hello to the given name."))
                .isLessThan(prompt.indexOf("Public Function Hello(name As String) As String"));
    }

    @Test
    void methodDocWithoutResolvableMethodIsAppendedAsBlock() {
        PxChunk doc = chunk("Example.Example.Ghost.doc", "Example.Example.Ghost", "methodDoc", """
                ' Documents a method that is not in the store.
                """);
        chunkDao.add(doc);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(doc, 1.0)), sp).toString();

        assertThat(prompt).contains("## VisualBasic-Dokumentation Example.Example.Ghost.doc");
        assertThat(prompt).contains("' Documents a method that is not in the store.");
    }

    // ---- addImports: frame lookup branches ----

    @Test
    void importsChunkWithFrameParentIsInsertedBeforeFrameHeading() {
        PxChunk frame = chunk("Example.Example", null, "classFrame", """
                Public Module Example
                    Public Sub Work()
                    End Sub
                End Module
                """);
        // parent = the frame id, so the imports chunk is a child of the frame in the session
        // tree and is visited after the frame block (with its heading) is in the prompt
        PxChunk imports = chunk("Example.imports", "Example.Example", "imports", """
                Imports System.Collections.Generic
                """);
        chunkDao.add(frame, imports);

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(frame, 1.0), new ScoredChunk(imports, 1.0)), sp).toString();

        assertThat(prompt.indexOf("Imports System.Collections.Generic"))
                .isLessThan(prompt.indexOf("Public Module Example"));
    }

    @Test
    void importsChunkFallsBackToParentFrameWhenExactIdMissing() {
        PxChunk frame = chunk("Example.Example", null, "classFrame", """
                Public Module Example
                    Public Sub Work()
                    End Sub
                End Module
                """);
        // id without the "Module.Module" shape: the exact lookup ("Example2.Example2") misses,
        // so the parent lookup must find the frame
        PxChunk imports = chunk("Example2.imports", "Example.Example", "imports", """
                Imports System.IO
                """);
        chunkDao.add(frame, imports);

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(frame, 1.0), new ScoredChunk(imports, 1.0)), sp).toString();

        assertThat(prompt.indexOf("Imports System.IO"))
                .isLessThan(prompt.indexOf("Public Module Example"));
    }

    @Test
    void importsChunkWithoutFrameIsAppendedAsBlock() {
        // no frame in the store and no resolvable parent: the imports block is appended
        PxChunk imports = chunk("Example.imports", "Example", "imports", """
                Imports System.Collections.Generic
                """);
        chunkDao.add(imports);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(imports, 1.0)), sp).toString();

        assertThat(prompt).contains("## VisualBasic-Imports Example.imports");
        assertThat(prompt).contains("Imports System.Collections.Generic");
    }

    @Test
    void importsChunkWithDotlessIdFallsBackToParentFrame() {
        PxChunk frame = chunk("Example.Example", null, "classFrame", """
                Public Module Example
                    Public Sub Work()
                    End Sub
                End Module
                """);
        // a dotless id: baseId returns the id itself, so the exact lookup misses
        PxChunk imports = chunk("imports", "Example.Example", "imports", """
                Imports System.Net
                """);
        chunkDao.add(frame, imports);

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(frame, 1.0), new ScoredChunk(imports, 1.0)), sp).toString();

        assertThat(prompt.indexOf("Imports System.Net"))
                .isLessThan(prompt.indexOf("Public Module Example"));
    }

    // ---- replaceFirstSignature / extendSimpleStubEnd: whitespace variants ----

    @Test
    void signatureWithDifferentWhitespaceIsReplacedViaNormalizedRange() {
        // the frame stub uses double spaces, the method chunk single spaces: the exact
        // indexOf misses, so the token-based normalized range must be used
        PxChunk frame = chunk("Example.Example", null, "classFrame", """
                Public Module Example
                    Public  Function  Hello(name As String) As String
                    End Function
                End Module
                """);
        PxChunk method = chunk("Example.Example.Hello", "Example.Example", "method", """
                Public Function Hello(name As String) As String
                    Return "Hallo " & name
                End Function
                """);
        PxChunk doc = chunk("Example.Example.Hello.doc", "Example.Example.Hello", "methodDoc", """
                ' Says hello to the given name.
                """);
        chunkDao.add(frame, method, doc);

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(frame, 1.0), new ScoredChunk(method, 1.0)), sp).toString();

        assertThat(prompt).contains("Return \"Hallo \" & name");
        assertThat(prompt).contains("' Says hello to the given name.");
        assertThat(prompt).doesNotContain("Public  Function  Hello");   // the stub is gone
    }

    @Test
    void signatureFollowedByTrailingSpacesExtendsToEndLine() {
        PxChunk frame = chunk("Example.Example", null, "classFrame", """
                Public Module Example
                    Public Function Hello(name As String) As String
                    End Function
                End Module
                """);
        // trailing spaces after the signature line in the frame stub
        frame.setContent("Public Module Example\n    Public Function Hello(name As String) As String   \n    End Function\nEnd Module\n");
        PxChunk method = chunk("Example.Example.Hello", "Example.Example", "method", """
                Public Function Hello(name As String) As String
                    Return "Hallo"
                End Function
                """);
        chunkDao.add(frame, method);

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(frame, 1.0), new ScoredChunk(method, 1.0)), sp).toString();

        assertThat(prompt).contains("Return \"Hallo\"");
        assertThat(prompt).doesNotContain("End Function\nEnd Function");   // the stub's End line was consumed
    }

    @Test
    void signatureFollowedByCrLfLineEndingExtendsToEndLine() {
        PxChunk frame = chunk("Example.Example", null, "classFrame", "x");
        frame.setContent("Public Module Example\r\n    Public Function Hello(name As String) As String\r\n    End Function\r\nEnd Module\r\n");
        PxChunk method = chunk("Example.Example.Hello", "Example.Example", "method", """
                Public Function Hello(name As String) As String
                    Return "Hallo"
                End Function
                """);
        chunkDao.add(frame, method);

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(frame, 1.0), new ScoredChunk(method, 1.0)), sp).toString();

        assertThat(prompt).contains("Return \"Hallo\"");
    }

    @Test
    void signatureFollowedByBlankLineThenEndLineExtendsOverBlankLine() {
        PxChunk frame = chunk("Example.Example", null, "classFrame", "x");
        frame.setContent("Public Module Example\n    Public Function Hello(name As String) As String\n\n    End Function\nEnd Module\n");
        PxChunk method = chunk("Example.Example.Hello", "Example.Example", "method", """
                Public Function Hello(name As String) As String
                    Return "Hallo"
                End Function
                """);
        chunkDao.add(frame, method);

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(frame, 1.0), new ScoredChunk(method, 1.0)), sp).toString();

        assertThat(prompt).contains("Return \"Hallo\"");
        assertThat(prompt).doesNotContain("End Function\nEnd Function");
    }

    @Test
    void signatureFollowedByNonEndLineOnlyReplacesSignature() {
        // the line after the signature is not an End member: only the signature itself is replaced
        PxChunk frame = chunk("Example.Example", null, "classFrame", "x");
        frame.setContent("Public Module Example\n    Public Function Hello(name As String) As String\n        Dim x As Integer\nEnd Module\n");
        PxChunk method = chunk("Example.Example.Hello", "Example.Example", "method", """
                Public Function Hello(name As String) As String
                    Return "Hallo"
                End Function
                """);
        chunkDao.add(frame, method);

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(frame, 1.0), new ScoredChunk(method, 1.0)), sp).toString();

        assertThat(prompt).contains("Return \"Hallo\"");
        assertThat(prompt).contains("Dim x As Integer");   // the stub body is kept
    }

    @Test
    void signatureAtEndOfPromptWithoutTrailingNewline() {
        // no trailing newline after the End line, and the signature is the last line:
        // both the lineEnd<0 branch and the exhausted-cursor branch of extendSimpleStubEnd
        PxChunk frame = chunk("Example.Example", null, "classFrame", "x");
        frame.setContent("Public Module Example\n    Public Function Hello(name As String) As String\nEnd Function");
        PxChunk method = chunk("Example.Example.Hello", "Example.Example", "method", """
                Public Function Hello(name As String) As String
                    Return "Hallo"
                End Function
                """);
        chunkDao.add(frame, method);

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(frame, 1.0), new ScoredChunk(method, 1.0)), sp).toString();

        assertThat(prompt).contains("Return \"Hallo\"");
    }

    @Test
    void importsChunkWhoseFrameIsNotInPromptIsAppendedAsBlock() {
        // the frame exists in the DAO (so findFrameForImports succeeds via the exact
        // "Module.Module" id lookup), but it is NOT an ancestor of the imports chunk, so
        // the session tree does not contain it: its heading is not in the prompt, and the
        // imports block is appended as a standalone block instead of being inserted
        PxChunk frame = chunk("Example.Example", null, "classFrame", """
                Public Module Example
                    Public Sub Work()
                    End Sub
                End Module
                """);
        PxChunk imports = chunk("Example.imports", null, "imports", """
                Imports System.IO
                """);
        chunkDao.add(frame, imports);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(imports, 1.0)), sp).toString();

        assertThat(prompt).contains("Imports System.IO");
        assertThat(prompt).contains("## VisualBasic-Imports Example.imports");   // appended, not inserted
        assertThat(prompt).doesNotContain("Public Module Example");
    }

    @Test
    void methodSignatureNotMatchingFrameStubIsAppendedAsBlock() {
        // the frame stub declares a different signature (different tokens, not just
        // whitespace): neither the exact nor the normalized lookup finds it, so the
        // method is appended as a standalone block
        PxChunk frame = chunk("Example.Example", null, "classFrame", """
                Public Module Example
                    Public Function Goodbye(name As String) As String
                    End Function
                End Module
                """);
        PxChunk method = chunk("Example.Example.Hello", "Example.Example", "method", """
                Public Function Hello(name As String) As String
                    Return "Hallo " & name
                End Function
                """);
        chunkDao.add(frame, method);

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(frame, 1.0), new ScoredChunk(method, 1.0)), sp).toString();

        assertThat(prompt).contains("## VisualBasic-Methode Example.Example.Hello");
        assertThat(prompt).contains("Return \"Hallo \" & name");
        assertThat(prompt).contains("Public Function Goodbye(name As String) As String");   // stub untouched
    }

    @Test
    void signatureAsLastLineOfPromptExhaustsCursor() {
        // the signature is the very last line (no End line, no trailing newline):
        // the cursor runs past the end of the prompt and the stub end stays the signature end
        PxChunk frame = chunk("Example.Example", null, "classFrame", "x");
        frame.setContent("Public Module Example\n    Public Function Hello(name As String) As String");
        PxChunk method = chunk("Example.Example.Hello", "Example.Example", "method", """
                Public Function Hello(name As String) As String
                    Return "Hallo"
                End Function
                """);
        chunkDao.add(frame, method);

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(frame, 1.0), new ScoredChunk(method, 1.0)), sp).toString();

        assertThat(prompt).contains("Return \"Hallo\"");
    }

    private PxChunk chunk(String id, String parent, String section, String content) {
        return PxChunk.create(
                c -> c.setId(id),
                c -> c.setParent(parent),
                c -> c.setContent(content),
                c -> c.setMimeType("text/x-visual-basic-code"),
                c -> c.setPart(0),
                c -> c.setTotal(1),
                c -> c.setOverlap(0),
                c -> c.setSize(content.length()),
                c -> c.getMetadata().put("visualbasic_code_section", section)
        );
    }

    private static class InMemoryChunkDao implements PxChunkDao {
        private final PrjXPEmbeddingStoreReference reference = new PrjXPEmbeddingStoreReference();
        private final Map<String, List<PxChunk>> chunksById = new HashMap<>();

        InMemoryChunkDao() {
            reference.setDefault(true);
        }

        void add(PxChunk... chunks) {
            for (PxChunk chunk : chunks) {
                chunksById.computeIfAbsent(chunk.getId(), id -> new ArrayList<>()).add(chunk);
            }
        }

        @Override
        public PrjXPEmbeddingStoreReference getStoreReference() {
            return reference;
        }

        @Override
        public List<PxChunk> findById(String id) {
            return new ArrayList<>(chunksById.getOrDefault(id, List.of()));
        }

        @Override
        public List<PxChunk> findByMetaData(Map<String, String> metaData) {
            return List.of();
        }

        @Override
        public List<PxChunk> findRelevant(String question, int maxResults, double minScore) {
            return List.of();
        }

        @Override
        public Stream<PxChunk> findAll() {
            return chunksById.values().stream().flatMap(List::stream);
        }
    }
}
