package de.spraener.prjxp.lpcobol.syntax;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class CobolSourceReaderTest {

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/cobol/" + name);
    }

    @Test
    void expandTabsAtEightColumnStops() {
        assertThat(CobolSourceReader.expandTabs("a\tb")).isEqualTo("a       b");
        assertThat(CobolSourceReader.expandTabs("\t")).isEqualTo("        ");
        assertThat(CobolSourceReader.expandTabs("12345678\t")).isEqualTo("12345678        ");
        assertThat(CobolSourceReader.expandTabs("ab\tc")).isEqualTo("ab      c");
        assertThat(CobolSourceReader.expandTabs("no tabs")).isEqualTo("no tabs");
        assertThat(CobolSourceReader.expandTabs("")).isEmpty();
    }

    @Test
    void detectFormatReturnsFixedForFixedLines() {
        String[] lines = {
                "0001  * comment",
                "0002   IDENTIFICATION DIVISION.",
                "0003   PROGRAM-ID. X.",
                "0004  - CONTINUATION",
                "0005D DEBUG LINE",
                "0006  / slash comment",
        };
        assertThat(CobolSourceReader.detectFormat(lines)).isEqualTo(CobolFormat.FIXED);
    }

    @Test
    void detectFormatReturnsFreeForFreeLines() {
        String[] lines = {
                "IDENTIFICATION DIVISION.",
                "PROGRAM-ID. X.",
                "    MOVE A TO B.",
        };
        assertThat(CobolSourceReader.detectFormat(lines)).isEqualTo(CobolFormat.FREE);
    }

    @Test
    void detectFormatAppliesSeventyPercentRule() {
        String fixed = "0001   CODE LINE HERE";
        String free = "IDENTIFICATION DIVISION.";
        // 7 of 10 lines vote fixed -> exactly 70 % -> FIXED
        String[] atSeventy = {fixed, fixed, fixed, fixed, fixed, fixed, fixed, free, free, free};
        assertThat(CobolSourceReader.detectFormat(atSeventy)).isEqualTo(CobolFormat.FIXED);
        // 6 of 10 lines vote fixed -> 60 % -> FREE
        String[] belowSeventy = {fixed, fixed, fixed, fixed, fixed, fixed, free, free, free, free};
        assertThat(CobolSourceReader.detectFormat(belowSeventy)).isEqualTo(CobolFormat.FREE);
    }

    @Test
    void detectFormatIgnoresShortAndBlankLines() {
        String[] lines = {"AB", "CD", "   ", "", "0001   CODE"};
        // only the last line votes -> 100 % -> FIXED
        assertThat(CobolSourceReader.detectFormat(lines)).isEqualTo(CobolFormat.FIXED);
        assertThat(CobolSourceReader.detectFormat(new String[]{})).isEqualTo(CobolFormat.FREE);
        assertThat(CobolSourceReader.detectFormat(new String[]{"   ", "AB"})).isEqualTo(CobolFormat.FREE);
    }

    @Test
    void codeAreaTakesColumnsEightToSeventyTwo() {
        String line = "0001   HELLO" + " ".repeat(60) + "TRUNCATED";
        assertThat(line).hasSize(81);
        assertThat(CobolSourceReader.codeArea(line)).isEqualTo("HELLO" + " ".repeat(60));
    }

    @Test
    void codeAreaOfShortLines() {
        assertThat(CobolSourceReader.codeArea("0001   AB")).isEqualTo("AB");
        assertThat(CobolSourceReader.codeArea("0001   A")).isEqualTo("A");
        assertThat(CobolSourceReader.codeArea("0001  A")).isEmpty(); // 7 chars: no column 8
        assertThat(CobolSourceReader.codeArea("0001")).isEmpty();
    }

    @Test
    void isCommentLinePerFormat() {
        assertThat(CobolSourceReader.isCommentLine("0001  * comment", CobolFormat.FIXED)).isTrue();
        assertThat(CobolSourceReader.isCommentLine("0001  / comment", CobolFormat.FIXED)).isTrue();
        assertThat(CobolSourceReader.isCommentLine("0001  CODE", CobolFormat.FIXED)).isFalse();
        assertThat(CobolSourceReader.isCommentLine("* comment", CobolFormat.FREE)).isTrue();
        assertThat(CobolSourceReader.isCommentLine("*> comment", CobolFormat.FREE)).isTrue();
        assertThat(CobolSourceReader.isCommentLine("  * indented", CobolFormat.FREE)).isTrue();
        assertThat(CobolSourceReader.isCommentLine("CODE", CobolFormat.FREE)).isFalse();
    }

    @Test
    void readsFixedProgramFixture() throws IOException {
        CobolSource source = new CobolSourceReader().read(fixture("FixedProgram.cbl"));
        assertThat(source.format()).isEqualTo(CobolFormat.FIXED);
        assertThat(source.rawLines()).hasSize(44); // 43 lines + trailing empty after final newline
        assertThat(source.rawLines()[0]).isEqualTo("0001  * TACARA - FIXED FORMAT TEST PROGRAM");
        assertThat(source.codeLines()).hasSize(35);

        // comment lines never become logical lines
        assertThat(source.codeLines().get(0).fromLine()).isEqualTo(2);
        assertThat(source.codeLines().get(0).text().trim()).isEqualTo("IDENTIFICATION DIVISION.");

        // '-' continuation merges into one logical line, fromLine of first, toLine of last
        CobolLogicalLine move = source.codeLines().get(23);
        assertThat(move.fromLine()).isEqualTo(25);
        assertThat(move.toLine()).isEqualTo(26);
        assertThat(move.text().trim()).isEqualTo("MOVE 'TACMENU' TO WS-PGM   .");

        // EXEC CICS block across four physical lines is one logical line
        CobolLogicalLine xctl = source.codeLines().get(26);
        assertThat(xctl.fromLine()).isEqualTo(29);
        assertThat(xctl.toLine()).isEqualTo(32);
        assertThat(xctl.text()).isEqualTo("EXEC CICS XCTL PROGRAM('TACMENU') MAP FULL END-EXEC.");

        // EXEC CICS block across three physical lines is one logical line
        CobolLogicalLine link = source.codeLines().get(27);
        assertThat(link.fromLine()).isEqualTo(33);
        assertThat(link.toLine()).isEqualTo(35);
        assertThat(link.text()).isEqualTo("EXEC CICS LINK PROGRAM(WS-PGM) END-EXEC.");
    }

    @Test
    void readsFreeProgramFixture() throws IOException {
        CobolSource source = new CobolSourceReader().read(fixture("FreeProgram.cbl"));
        assertThat(source.format()).isEqualTo(CobolFormat.FREE);
        // 15 lines, no comments -> 15 logical lines
        assertThat(source.codeLines()).hasSize(15);
        assertThat(source.codeLines().get(0).text()).isEqualTo(">>SOURCE FORMAT FREE");
    }

    @Test
    void readsCopybookFixture() throws IOException {
        CobolSource source = new CobolSourceReader().read(fixture("FixedCopybook.cpy"));
        assertThat(source.format()).isEqualTo(CobolFormat.FIXED);
        // 9 lines, 2 comment lines -> 7 logical lines
        assertThat(source.codeLines()).hasSize(7);
    }

    @Test
    void stripsInlineCommentsInBothFormats() throws IOException {
        Path dir = Files.createTempDirectory("cobol");
        Path fixed = dir.resolve("Fixed.cbl");
        Files.writeString(fixed, "0001   MOVE A TO B *> trailing comment\n0002   MOVE C TO D\n");
        CobolSource fixedSource = new CobolSourceReader().read(fixed.toFile());
        assertThat(fixedSource.format()).isEqualTo(CobolFormat.FIXED);
        assertThat(fixedSource.codeLines().get(0).text().trim()).isEqualTo("MOVE A TO B");

        Path free = dir.resolve("Free.cbl");
        Files.writeString(free, "IDENTIFICATION DIVISION. *> trailing comment\nDATA DIVISION.\n");
        CobolSource freeSource = new CobolSourceReader().read(free.toFile());
        assertThat(freeSource.format()).isEqualTo(CobolFormat.FREE);
        assertThat(freeSource.codeLines().get(0).text().trim()).isEqualTo("IDENTIFICATION DIVISION.");
    }

    @Test
    void continuationWithoutPreviousCodeLineIsNormalLine() throws IOException {
        Path dir = Files.createTempDirectory("cobol");
        Path f = dir.resolve("Cont.cbl");
        Files.writeString(f, "0001  * comment\n0002  - ORPHAN CONTINUATION\n0003   CODE\n");
        CobolSource source = new CobolSourceReader().read(f.toFile());
        assertThat(source.codeLines()).hasSize(2);
        assertThat(source.codeLines().get(0).fromLine()).isEqualTo(1);
        assertThat(source.codeLines().get(0).text().trim()).isEqualTo("ORPHAN CONTINUATION");
    }

    @Test
    void fileWithoutCodeYieldsEmptyList() throws IOException {
        Path dir = Files.createTempDirectory("cobol");
        Path f = dir.resolve("Empty.cbl");
        Files.writeString(f, "0001  * only a comment\n0002  / another\n");
        assertThat(new CobolSourceReader().read(f.toFile()).codeLines()).isEmpty();
    }

    @Test
    void crlfAndLfVersionsProduceIdenticalSources(@TempDir Path tempDir) throws IOException {
        Path lf = fixture("FixedProgram.cbl").toPath();
        String content = Files.readString(lf, StandardCharsets.UTF_8).replace("\n", "\r\n");
        Path crlf = tempDir.resolve("FixedProgramCrlf.cbl");
        Files.writeString(crlf, content, StandardCharsets.UTF_8);
        CobolSourceReader reader = new CobolSourceReader();
        CobolSource lfSource = reader.read(lf.toFile());
        CobolSource crlfSource = reader.read(crlf.toFile());
        assertThat(crlfSource.format()).isEqualTo(lfSource.format());
        assertThat(crlfSource.rawLines()).containsExactly(lfSource.rawLines());
        assertThat(crlfSource.codeLines()).isEqualTo(lfSource.codeLines());
    }
}
