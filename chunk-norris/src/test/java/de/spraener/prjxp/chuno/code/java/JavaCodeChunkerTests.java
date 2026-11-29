package de.spraener.prjxp.chuno.code.java;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.SymbolMetadata;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
public class JavaCodeChunkerTests {

    private File toTmpFile(String name, String code) {
        String fileName = name + ".java";
        File tmp = new File(fileName);
        try (FileWriter writer = new FileWriter(tmp)) {
            writer.write(code);
            writer.flush();
        } catch (Exception e) {
            e.printStackTrace();
        }
        tmp = new File(fileName);
        tmp.deleteOnExit();
        return tmp;
    }

    @Autowired
    JavaCodeChunker uut;

    private static long countOccurrences(String haystack, String needle) {
        long count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }

    @Test
    public void testSimpleClass() throws Exception {
        File code = toTmpFile("TestClass",
                """
                        class TestClass {
                            /**
                              * A little java doc
                              */
                            public void testMethod(String s) { 
                                System.out.println("Hello, World!"); 
                            } 
                        }
                        """
        );
        List<PxChunk> chunkList = uut.chunk(code).toList();
        assertThat(chunkList)
                .isNotEmpty()
                .anyMatch(c -> c.getId().equals("TestClass") &&
                        c.getContent().contains("class TestClass {") &&
                        c.getContent().contains("void testMethod(String)")
                )
                .noneMatch(c -> c.getId().equals("TestClass.imports"))
                .anyMatch(c -> c.getId().equals("TestClass.void testMethod(String)") &&
                        c.getContent().equals(
                                        "    public void testMethod(String s) {\n" +
                                        "        System.out.println(\"Hello, World!\");\n" +
                                        "    }\n")
                )
                .anyMatch( c -> c.getId().equals("TestClass.void testMethod(String).javadoc") &&
                                c.getContent().contains("A little java doc")
                )
        ;
        // Chunk TestClass.dependencies siehe JavaDependenciesChunkerTests
    }

    @Test
    public void testSimpleClassWithPackageAndImports() throws Exception {
        File code = toTmpFile("TestClass",
                """
                        package de.spraener.test;
                        
                        import de.spraener.util.*;
                        
                        class TestClass {
                            public void testMethod(SprString s) { 
                                System.out.println("Hello, World!"); 
                            } 
                        }
                        """
        );
        Stream<PxChunk> chunks = uut.chunk(code);
        List<PxChunk> chunkList = chunks.toList();
        assertThat(chunkList)
                .isNotEmpty()
                .anyMatch(c -> {
                            return c.getId().equals("de.spraener.test.TestClass") &&
                                    c.getContent().contains("package de.spraener.test;") &&
                                    c.getContent().contains("import de.spraener.util.*;") &&
                                    c.getContent().contains("class TestClass {") &&
                                    c.getContent().contains("void testMethod(SprString)");
                        }
                )
                .anyMatch(c -> c.getId().equals("de.spraener.test.TestClass.imports") &&
                        c.getContent().contains("import de.spraener.util.*;")
                )
                .anyMatch(c -> c.getId().equals("de.spraener.test.TestClass.void testMethod(SprString)") &&
                        c.getContent().equals(
                                        "    public void testMethod(SprString s) {\n" +
                                        "        System.out.println(\"Hello, World!\");\n" +
                                        "    }\n")
                )
        ;
        // Chunk TestClass.dependencies siehe JavaDependenciesChunkerTests
    }

    @Test
    public void testSymbolMetadata() throws Exception {
        File code = toTmpFile("TestClass",
                """
                        package de.spraener.test;

                        import de.spraener.util.SprString;

                        class TestClass {
                            /**
                              * A little java doc
                              */
                            public void testMethod(SprString s) {
                                System.out.println("Hello, World!");
                            }
                        }
                        """
        );
        List<PxChunk> chunkList = uut.chunk(code).toList();

        assertThat(chunkList)
                .anyMatch(c -> c.getId().equals("de.spraener.test.TestClass") &&
                        "classFrame".equals(c.getMetadata().get(SymbolMetadata.SYMBOL_TYPE)) &&
                        "de.spraener.test.TestClass".equals(c.getMetadata().get(SymbolMetadata.SYMBOL_FQN)) &&
                        "TestClass".equals(c.getMetadata().get(SymbolMetadata.SYMBOL_NAME)))
                .anyMatch(c -> c.getId().equals("de.spraener.test.TestClass.void testMethod(SprString)") &&
                        "method".equals(c.getMetadata().get(SymbolMetadata.SYMBOL_TYPE)) &&
                        "de.spraener.test.TestClass#testMethod".equals(c.getMetadata().get(SymbolMetadata.SYMBOL_FQN)) &&
                        "testMethod".equals(c.getMetadata().get(SymbolMetadata.SYMBOL_NAME)) &&
                        "de.spraener.test.TestClass".equals(c.getMetadata().get(SymbolMetadata.SYMBOL_CONTAINER_FQN)) &&
                        SymbolMetadata.signatureHash("void testMethod(SprString)")
                                .equals(c.getMetadata().get(SymbolMetadata.SYMBOL_SIGNATURE_HASH)))
                .anyMatch(c -> c.getId().equals("de.spraener.test.TestClass.void testMethod(SprString).javadoc") &&
                        "methodDoc".equals(c.getMetadata().get(SymbolMetadata.SYMBOL_TYPE)) &&
                        "de.spraener.test.TestClass#testMethod".equals(c.getMetadata().get(SymbolMetadata.SYMBOL_FQN)))
                .anyMatch(c -> c.getId().equals("de.spraener.test.TestClass.imports") &&
                        "imports".equals(c.getMetadata().get(SymbolMetadata.SYMBOL_TYPE)) &&
                        "de.spraener.test.TestClass".equals(c.getMetadata().get(SymbolMetadata.SYMBOL_FQN)))
        ;
    }

    @Test
    public void testConstructors() throws Exception {
        File code = toTmpFile("ConstructorClass",
                """
                        package de.spraener.test;

                        class ConstructorClass {
                            /**
                             * Primary constructor with Javadoc
                             */
                            public ConstructorClass(int x) {
                                this.x = x;
                            }

                            @Deprecated
                            public ConstructorClass(String s) {
                                this.s = s;
                            }

                            private int x;
                            private String s;

                            public void doSomething() {
                                System.out.println(x);
                            }
                        }
                        """
        );
        List<PxChunk> chunkList = uut.chunk(code).toList();

        // Constructor with Javadoc. Note: getDeclarationAsString(false,false,false) yields
        // "ConstructorClass(int)" — no modifiers, no parameter names (same convention as methods).
        assertThat(chunkList)
                .anyMatch(c -> c.getId().equals("de.spraener.test.ConstructorClass.ConstructorClass(int)") &&
                        "constructor".equals(c.getMetadata().get("java_code_section")) &&
                        c.getContent().contains("this.x = x;")
                )
                .anyMatch(c -> c.getId().equals("de.spraener.test.ConstructorClass.ConstructorClass(int).javadoc") &&
                        "methodDoc".equals(c.getMetadata().get("java_code_section")) &&
                        c.getContent().contains("Primary constructor with Javadoc")
                );

        // Constructor with annotation — the annotation must appear exactly once (no duplication)
        assertThat(chunkList)
                .anyMatch(c -> c.getId().equals("de.spraener.test.ConstructorClass.ConstructorClass(String)") &&
                        "constructor".equals(c.getMetadata().get("java_code_section")) &&
                        countOccurrences(c.getContent(), "@Deprecated") == 1 &&
                        c.getContent().contains("this.s = s;")
                );

        // Frame unit must contain constructor signature lines
        assertThat(chunkList)
                .anyMatch(c -> c.getId().equals("de.spraener.test.ConstructorClass") &&
                        "classFrame".equals(c.getMetadata().get("java_code_section")) &&
                        c.getContent().contains("ConstructorClass(int)") &&
                        c.getContent().contains("ConstructorClass(String)")
                );

        // Method still works
        assertThat(chunkList)
                .anyMatch(c -> c.getId().equals("de.spraener.test.ConstructorClass.void doSomething()") &&
                        "method".equals(c.getMetadata().get("java_code_section"))
                );
    }

    @Test
    public void testEnumConstants() throws Exception {
        // Note: a constant with BOTH a constructor arg AND a body (e.g. "GREEN(int v) { ... }")
        // is not parseable by JavaParser, so we use separate constants: one with args, one with body.
        File code = toTmpFile("Color",
                """
                        package de.spraener.test;

                        public enum Color {
                            RED,
                            GREEN(42),
                            BLUE {
                                public String toString() { return "Blue"; }
                            };

                            private int value;

                            Color() { this.value = 0; }
                            Color(int v) { this.value = v; }

                            public int getValue() { return value; }
                        }
                        """
        );
        List<PxChunk> chunkList = uut.chunk(code).toList();

        // Enum constants unit — all constants + the ';' separator, but NOT the following field
        assertThat(chunkList)
                .anyMatch(c -> c.getId().equals("de.spraener.test.Color.constants") &&
                        "enumConstants".equals(c.getMetadata().get("java_code_section")) &&
                        "de.spraener.test.Color".equals(c.getParent()) &&
                        c.getContent().contains("RED,") &&
                        c.getContent().contains("GREEN(42)") &&
                        c.getContent().contains("BLUE {") &&
                        c.getContent().contains(";") &&
                        !c.getContent().contains("private int value")
                );

        // Other chunks still present: method, frame, etc.
        assertThat(chunkList)
                .anyMatch(c -> c.getId().equals("de.spraener.test.Color") &&
                        "classFrame".equals(c.getMetadata().get("java_code_section"))
                )
                .anyMatch(c -> c.getId().equals("de.spraener.test.Color.int getValue()") &&
                        "method".equals(c.getMetadata().get("java_code_section"))
                );
    }

    @Test
    public void testNestedTypes() throws Exception {
        File code = toTmpFile("OuterClass",
                """
                        package de.spraener.test;

                        public class OuterClass {

                            private String outerField;

                            public void outerMethod() {
                                System.out.println(outerField);
                            }

                            class InnerClass {
                                private int innerValue;

                                public void doInnerWork() {
                                    System.out.println(innerValue);
                                }
                            }

                            static enum NestedEnum {
                                ALPHA, BETA;

                                private NestedEnum() {}
                            }
                        }
                        """
        );
        List<PxChunk> chunkList = uut.chunk(code).toList();

        // Frame units for all three types: outer, inner, nested enum
        assertThat(chunkList)
                .anyMatch(c -> c.getId().equals("de.spraener.test.OuterClass") &&
                        "classFrame".equals(c.getMetadata().get("java_code_section")) &&
                        c.getContent().contains("class OuterClass {") &&
                        c.getContent().contains("String outerField") &&
                        c.getContent().contains("void outerMethod()"))
                .anyMatch(c -> c.getId().equals("de.spraener.test.OuterClass.InnerClass") &&
                        "classFrame".equals(c.getMetadata().get("java_code_section")) &&
                        c.getContent().contains("class InnerClass {") &&
                        c.getContent().contains("int innerValue") &&
                        c.getContent().contains("void doInnerWork()"))
                .anyMatch(c -> c.getId().equals("de.spraener.test.OuterClass.NestedEnum") &&
                        "classFrame".equals(c.getMetadata().get("java_code_section")) &&
                        c.getContent().contains("enum NestedEnum {"));

        // Method unit for inner class method
        assertThat(chunkList)
                .anyMatch(c -> c.getId().equals("de.spraener.test.OuterClass.InnerClass.void doInnerWork()") &&
                        "method".equals(c.getMetadata().get("java_code_section")) &&
                        c.getContent().contains("System.out.println(innerValue)"));

        // Enum constants unit for nested enum
        assertThat(chunkList)
                .anyMatch(c -> c.getId().equals("de.spraener.test.OuterClass.NestedEnum.constants") &&
                        "enumConstants".equals(c.getMetadata().get("java_code_section")) &&
                        c.getContent().contains("ALPHA") &&
                        c.getContent().contains("BETA"));

        // Outer class method still works (regression)
        assertThat(chunkList)
                .anyMatch(c -> c.getId().equals("de.spraener.test.OuterClass.void outerMethod()") &&
                        "method".equals(c.getMetadata().get("java_code_section")));
    }

    @Test
    public void testParseFailureRawFallback() throws Exception {
        // Unparseable file: missing closing brace, 30+ lines
        String code = """
                package de.spraener.test;

                import java.util.List;
                import java.util.ArrayList;

                /**
                 * This class has a syntax error.
                 * The closing brace is missing on purpose.
                 */
                public class BrokenClass {

                    private String name;
                    private int    value;
                    private List<String> items = new ArrayList<>();

                    /** Default constructor */
                    public BrokenClass() {
                        this.name = "default";
                        this.value = 0;
                    }

                    /** Constructor with name */
                    public BrokenClass(String name) {
                        this.name = name;
                        this.value = 42;
                    }

                    public void doWork() {
                        System.out.println(name);
                        for (String item : items) {
                            System.out.println(item);
                        }
                    }

                    public String getName() { return name; }
                    public void  setName(String n) { this.name = n; }
                    public int   getValue() { return value; }
                    public void  setValue(int v) { this.value = v; }

                // MISSING CLOSING BRACE — triggers ParseProblemException
                """;
        File codeFile = toTmpFile("BrokenClass", code);
        List<String> codeLines = Files.readAllLines(codeFile.toPath(), StandardCharsets.UTF_8);
        String expectedContent = String.join("\n", codeLines);

        List<PxChunk> chunkList = uut.chunk(codeFile).toList();

        // At least one rawFile unit
        assertThat(chunkList)
                .isNotEmpty()
                .anyMatch(c -> "rawFile".equals(c.getMetadata().get("java_code_section")))
                .anyMatch(c -> "text/x-java-code".equals(c.getMimeType()))
                .allSatisfy(c -> {
                    if ("rawFile".equals(c.getMetadata().get("java_code_section"))) {
                        assertThat(c.getId()).isEqualTo(codeFile.getAbsolutePath());
                    }
                });

        // Concatenate all rawFile part contents (with '\n' between parts, mirroring the
        // provider's frames.isEmpty() fallback) and verify they reconstruct the file text exactly
        String reconstructed = chunkList.stream()
                .filter(c -> "rawFile".equals(c.getMetadata().get("java_code_section")))
                .sorted((a, b) -> Integer.compare(a.getPart(), b.getPart()))
                .map(PxChunk::getContent)
                .collect(java.util.stream.Collectors.joining("\n"));

        assertThat(reconstructed).isEqualTo(expectedContent);
    }

    @Test
    public void testParseableFileNoRawFallback() throws Exception {
        // Parseable file — rawFile fallback must NOT trigger
        File code = toTmpFile("GoodClass",
                """
                        package de.spraener.test;

                        public class GoodClass {
                            private int x = 1;
                            private int y = 2;

                            public GoodClass() {}

                            public void doSomething() {
                                System.out.println(x + y);
                            }

                            public int getX() { return x; }
                            public void setX(int x) { this.x = x; }

                            public int getY() { return y; }
                            public void setY(int y) { this.y = y; }

                            @Override
                            public String toString() {
                                return "GoodClass{" + x + ", " + y + "}";
                            }
                        }
                        """
        );

        List<PxChunk> chunkList = uut.chunk(code).toList();

        // No rawFile units should exist
        assertThat(chunkList)
                .noneMatch(c -> "rawFile".equals(c.getMetadata().get("java_code_section")));
    }

    @Test
    public void testParseFailureRawFallbackMultiPart() throws Exception {
        // >10k chars with a syntax error (missing closing brace) → multiple line-aligned parts
        StringBuilder sb = new StringBuilder("package de.spraener.test;\n\npublic class BigBroken {\n");
        for (int i = 0; i < 400; i++) {
            sb.append("    private int field").append(i).append(" = ").append(i).append(";\n");
        }
        File codeFile = toTmpFile("BigBroken", sb.toString());
        List<String> codeLines = Files.readAllLines(codeFile.toPath(), StandardCharsets.UTF_8);
        String expectedContent = String.join("\n", codeLines);

        List<PxChunk> chunkList = uut.chunk(codeFile).toList();
        List<PxChunk> parts = chunkList.stream()
                .filter(c -> "rawFile".equals(c.getMetadata().get("java_code_section")))
                .sorted((a, b) -> Integer.compare(a.getPart(), b.getPart()))
                .toList();

        assertThat(parts).isNotEmpty();
        assertThat(parts.get(0).getTotal()).isGreaterThan(1);

        // Line-aligned tiling: parts cover the file lines contiguously, no gaps, no overlaps
        assertThat(parts.get(0).getFromLine()).isEqualTo("1");
        for (int i = 1; i < parts.size(); i++) {
            assertThat(parts.get(i).getFromLine()).isEqualTo(parts.get(i - 1).getToLine());
        }
        assertThat(parts.get(parts.size() - 1).getToLine()).isEqualTo("" + (codeLines.size() + 1));

        // The provider's '\n'-separated concatenation reconstructs the file text exactly
        String reconstructed = String.join("\n", parts.stream().map(PxChunk::getContent).toList());
        assertThat(reconstructed).isEqualTo(expectedContent);
    }

    @Test
    public void testClassFramePrefixIsLineFaithful() throws Exception {
        String source = String.join("\n",
                "package de.spraener.test;",
                "",
                "",
                "import java.util.List;",
                "",
                "public class Framed {",
                "",
                "    private int value;",
                "",
                "    public int getValue() { return value; }",
                "}");
        File code = toTmpFile("Framed", source);

        List<PxChunk> chunkList = uut.chunk(code).toList();
        PxChunk frame = chunkList.stream()
                .filter(c -> "classFrame".equals(c.getMetadata().get("java_code_section")))
                .findFirst().orElseThrow();

        String[] lines = frame.getContent().split("\n", -1);
        int base = Integer.parseInt(frame.getFromLine());
        int classIdx = indexOfLine(lines, "public class Framed");
        int fieldIdx = indexOfLine(lines, "private int value;");
        int methodIdx = indexOfLine(lines, "int getValue()");

        // the verbatim prefix maps 1:1 to source lines (no package/import drift)
        assertThat(classIdx).isEqualTo(5);
        assertThat(base + classIdx).isEqualTo(6);
        assertThat(base + fieldIdx).isEqualTo(8);
        assertThat(frame.getMetadata().get(PxChunk.PXCHUNK_VERBATIM_LINES)).isEqualTo("1-8");
        // the synthetic signature block lies beyond the verbatim range
        assertThat(methodIdx).isGreaterThan(fieldIdx);
        assertThat(base + methodIdx).isGreaterThan(8);
    }

    @Test
    public void testNestedClassFramePrefixStartsAtItsOwnDeclaration() throws Exception {
        String source = String.join("\n",
                "package de.spraener.test;",
                "",
                "public class Outer {",
                "",
                "    class Inner {",
                "        private int value;",
                "    }",
                "}");
        File code = toTmpFile("Outer", source);

        List<PxChunk> chunkList = uut.chunk(code).toList();
        PxChunk inner = chunkList.stream()
                .filter(c -> "de.spraener.test.Outer.Inner".equals(c.getId()))
                .findFirst().orElseThrow();

        String[] lines = inner.getContent().split("\n", -1);
        assertThat(lines[0]).contains("class Inner {");
        assertThat(inner.getMetadata().get(PxChunk.PXCHUNK_VERBATIM_LINES)).isEqualTo("5-6");
    }

    private static int indexOfLine(String[] lines, String needle) {
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].contains(needle)) {
                return i;
            }
        }
        return -1;
    }

    @Test
    public void testClassFrameHeaderSurvivesAnnotationWithArrayLiteral() throws Exception {
        String source = String.join("\n",
                "package de.spraener.test;",
                "",
                "import java.util.List;",
                "",
                "@Component(\"annotated\")",
                "@Profile({SpringProfiles.BUILDER_API})",
                "public class Annotated {",
                "",
                "    public int getValue() { return value; }",
                "}");
        File code = toTmpFile("Annotated", source);

        List<PxChunk> chunkList = uut.chunk(code).toList();
        PxChunk frame = chunkList.stream()
                .filter(c -> "classFrame".equals(c.getMetadata().get("java_code_section")))
                .findFirst().orElseThrow();

        String[] lines = frame.getContent().split("\n", -1);
        int classIdx = indexOfLine(lines, "public class Annotated {");
        assertThat(classIdx).isNotNegative();
        assertThat(Integer.parseInt(frame.getFromLine()) + classIdx).isEqualTo(7);
        assertThat(frame.getMetadata().get(PxChunk.PXCHUNK_VERBATIM_LINES)).isEqualTo("1-7");
    }

    @Test
    public void testClassFrameHeaderSpansMultiLineDeclaration() throws Exception {
        String source = String.join("\n",
                "package de.spraener.test;",
                "",
                "public class LongName",
                "        extends Base",
                "        implements Runnable {",
                "",
                "    private int value;",
                "",
                "    public void run() { }",
                "}");
        File code = toTmpFile("LongName", source);

        List<PxChunk> chunkList = uut.chunk(code).toList();
        PxChunk frame = chunkList.stream()
                .filter(c -> "classFrame".equals(c.getMetadata().get("java_code_section")))
                .findFirst().orElseThrow();

        String[] lines = frame.getContent().split("\n", -1);
        assertThat(lines[2]).isEqualTo("public class LongName");
        assertThat(lines[4]).contains("implements Runnable {");
        // the whole multi-line declaration is verbatim, the class line anchors exactly
        assertThat(frame.getMetadata().get(PxChunk.PXCHUNK_VERBATIM_LINES)).isEqualTo("1-7");
        assertThat(Integer.parseInt(frame.getFromLine()) + indexOfLine(lines, "public class LongName"))
                .isEqualTo(3);
    }

    @Test
    public void testPackageInfoIsChunkedAsPackageDocumentation() throws Exception {
        File code = toTmpFile("package-info",
                """
                        /**
                         * Package documentation for the test package.
                         */
                        package de.spraener.test.pkg;
                        """);

        List<PxChunk> chunkList = uut.chunk(code).toList();

        assertThat(chunkList).hasSize(1);
        PxChunk chunk = chunkList.get(0);
        assertThat(chunk.getMetadata().get("java_code_section")).isEqualTo("packageInfo");
        assertThat(chunk.getId()).isEqualTo("de.spraener.test.pkg.package-info");
        assertThat(chunk.getParent()).isEqualTo("de.spraener.test.pkg");
        assertThat(chunk.getEmbeddingPrefix()).isEqualTo("de.spraener.test.pkg");
        assertThat(chunk.getContent()).contains("Package documentation for the test package.");
        assertThat(chunk.getFromLine()).isEqualTo("1");
        assertThat(chunk.getToLine()).isEqualTo("4");
    }

    @Test
    public void testNonFileInputReturnsEmpty() throws Exception {
        // A directory named like a Java file: readAllLines fails, the raw-fallback re-read
        // fails as well → old behavior (empty stream), no exception escapes chunk()
        File dir = new File("NotAFile.java");
        assertThat(dir.mkdirs()).isTrue();
        try {
            List<PxChunk> chunkList = uut.chunk(dir).toList();
            assertThat(chunkList).isEmpty();
        } finally {
            assertThat(dir.delete()).isTrue();
        }
    }

    @Test
    public void testParseProblemBranchWhenFallbackReReadFails() throws Exception {
        // The file contains invalid Java (parse throws ParseProblemException), but the
        // raw-fallback re-read fails because the file "vanishes" between the two reads:
        // toPath() is scripted to point at a missing file from the second call on, while
        // the parser's FileInputStream (File.getPath) still reads the real file.
        File real = toTmpFile("VanishingBroken", "package de.spraener.test;\nclass { broken\n");
        File fake = new File(real.getParentFile(), real.getName()) {
            private int toPathCalls = 0;
            @Override
            public java.nio.file.Path toPath() {
                toPathCalls++;
                return toPathCalls == 1
                        ? real.toPath()
                        : java.nio.file.Path.of("vanished-" + real.getName());
            }
        };
        try {
            List<PxChunk> chunkList = uut.chunk(fake).toList();
            assertThat(chunkList).isEmpty();
        } finally {
            real.delete();
        }
    }

    @Test
    public void testGenericExceptionBranchWhenFallbackReReadSucceeds() throws Exception {
        // The file is readable via toPath(), but the parser's FileInputStream (which uses
        // File.getPath()) targets a vanished file → generic Exception → the raw-fallback
        // re-read succeeds and yields rawFile parts.
        File real = toTmpFile("ReadableGood", "package de.spraener.test;\npublic class Good { public void m() {} }\n");
        File fake = new File(real.getParentFile(), "vanished-" + real.getName()) {
            @Override
            public java.nio.file.Path toPath() {
                return real.toPath();
            }
        };
        try {
            List<PxChunk> chunkList = uut.chunk(fake).toList();
            assertThat(chunkList)
                    .isNotEmpty()
                    .allSatisfy(c -> assertThat(c.getMetadata().get("java_code_section")).isEqualTo("rawFile"));
        } finally {
            real.delete();
        }
    }

    @Test
    public void testBlankTypelessFileReturnsNoChunks() throws Exception {
        File code = toTmpFile("BlankFile", "   \n\t\n");
        List<PxChunk> chunkList = uut.chunk(code).toList();
        assertThat(chunkList).isEmpty();
    }

    @Test
    public void testModuleInfoGetsRawFileChunk() throws Exception {
        File code = toTmpFile("module-info", "module test.module {\n    requires java.base;\n}\n");
        List<PxChunk> chunkList = uut.chunk(code).toList();
        assertThat(chunkList).hasSize(1);
        PxChunk chunk = chunkList.get(0);
        assertThat(chunk.getMetadata().get("java_code_section")).isEqualTo("rawFile");
        assertThat(chunk.getId()).isEqualTo(code.getAbsolutePath());
        assertThat(chunk.getParent()).isNull();
        assertThat(chunk.getEmbeddingPrefix()).isNull();
    }

    @Test
    public void testPackageInfoWithoutPackageDeclaration() throws Exception {
        File code = toTmpFile("package-info", "/**\n * Doc without package.\n */\n");
        List<PxChunk> chunkList = uut.chunk(code).toList();
        assertThat(chunkList).hasSize(1);
        PxChunk chunk = chunkList.get(0);
        assertThat(chunk.getMetadata().get("java_code_section")).isEqualTo("packageInfo");
        assertThat(chunk.getId()).isEqualTo("package-info");
        assertThat(chunk.getParent()).isNull();
    }

    @Test
    public void testEnumWithoutConstants() throws Exception {
        File code = toTmpFile("EmptyEnum", "package de.spraener.test;\npublic enum EmptyEnum { ; }\n");
        List<PxChunk> chunkList = uut.chunk(code).toList();
        assertThat(chunkList).noneMatch(c -> c.getId().equals("de.spraener.test.EmptyEnum.constants"));
        assertThat(chunkList).anyMatch(c -> c.getId().equals("de.spraener.test.EmptyEnum"));
    }

    @Test
    public void testEnumConstantsExtendToSemicolonOnNextLine() throws Exception {
        File code = toTmpFile("SemiEnum", """
                package de.spraener.test;
                public enum SemiEnum {
                    A,
                    B
                    ;
                    private int value;
                }
                """);
        List<PxChunk> chunkList = uut.chunk(code).toList();
        PxChunk constants = chunkList.stream()
                .filter(c -> c.getId().equals("de.spraener.test.SemiEnum.constants"))
                .findFirst().orElseThrow();
        assertThat(constants.getContent())
                .contains("A,")
                .contains("B")
                .contains(";")
                .doesNotContain("private int value");
    }

    @Test
    public void testClassKeywordOnSeparateLine() throws Exception {
        // The declaration keyword and the type name are on different lines, so the
        // header scanner cannot locate the declaration and falls back to the range start.
        File code = toTmpFile("SplitDecl", "package de.spraener.test;\n\nclass\nSplitDecl {\n}\n");
        List<PxChunk> chunkList = uut.chunk(code).toList();
        assertThat(chunkList).anyMatch(c -> c.getId().equals("de.spraener.test.SplitDecl"));
    }

    /**
     * Writes a truncated copy of {@code real} (same file name, different directory) and returns
     * a {@link File} that resolves {@code getPath()} to the real file (what the parser's
     * {@code FileInputStream} reads) but {@code toPath()} to the truncated copy (what
     * {@code Files.readAllLines} reads). The file name must match, because JavaParser 3.28
     * derives the compilation unit's primary type from the storage file name.
     */
    private File truncatedView(File real, String truncatedContent) throws Exception {
        File otherDir = new File("src/test/tmp-truncated");
        otherDir.mkdirs();
        File shortFile = new File(otherDir, real.getName());
        try (FileWriter writer = new FileWriter(shortFile)) {
            writer.write(truncatedContent);
        }
        return new File(real.getParentFile(), real.getName()) {
            @Override
            public java.nio.file.Path toPath() {
                return shortFile.toPath();
            }
        };
    }

    @Test
    public void testHeaderScanFallsBackToDeclarationLine() throws Exception {
        // The real file (seen by the parser) has the declaration and the opening brace on
        // separate lines; the truncated view (seen via toPath) ends before the brace line,
        // so the forward scan finds no '{' and the header falls back to the declaration line.
        File real = toTmpFile("NoBody", "package de.spraener.test;\n\ninterface NoBody\n{\n}\n");
        File fake = truncatedView(real, "package de.spraener.test;\n\ninterface NoBody\n");
        try {
            List<PxChunk> chunkList = uut.chunk(fake).toList();
            assertThat(chunkList).anyMatch(c -> c.getId().equals("de.spraener.test.NoBody"));
        } finally {
            real.delete();
            new File("src/test/tmp-truncated", real.getName()).delete();
        }
    }

    @Test
    public void testTypeRangeBeyondReadLines() throws Exception {
        // The parser (FileInputStream via File.getPath) sees the full file, but readAllLines
        // (via File.toPath) sees a truncated view: the type's range starts beyond the last
        // read line, so the header scanner clamps to the last line.
        File real = toTmpFile("LateType", "package de.spraener.test;\n\nclass LateType {\n}\n");
        File fake = truncatedView(real, "package de.spraener.test;\n");
        try {
            List<PxChunk> chunkList = uut.chunk(fake).toList();
            assertThat(chunkList).anyMatch(c -> c.getId().equals("de.spraener.test.LateType"));
        } finally {
            real.delete();
            new File("src/test/tmp-truncated", real.getName()).delete();
        }
    }
}
