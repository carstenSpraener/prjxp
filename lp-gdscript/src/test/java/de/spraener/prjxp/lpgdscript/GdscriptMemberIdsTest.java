package de.spraener.prjxp.lpgdscript;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 01 (ID contract): {@link GdscriptMemberIds} is the single source of truth for the
 * GDScript id text shared by the chunker and the code-graph builder.
 */
class GdscriptMemberIdsTest {

    // ------------------------------------------------------------------ baseId

    @Test
    void baseId_prefersClassName() {
        assertThat(GdscriptMemberIds.baseId("Player", "player.gd")).isEqualTo("Player");
    }

    @Test
    void baseId_fallsBackToFileBaseName_whenClassNameNull() {
        assertThat(GdscriptMemberIds.baseId(null, "player.gd")).isEqualTo("player.gd");
    }

    @Test
    void baseId_fallsBackToFileBaseName_whenClassNameBlank() {
        assertThat(GdscriptMemberIds.baseId("", "x.gd")).isEqualTo("x.gd");
    }

    // ------------------------------------------------------------------ rebaseBaseId

    @Test
    void rebaseBaseId_rebasesBasenameIdToProjectRelPath() {
        assertThat(GdscriptMemberIds.rebaseBaseId("player.gd", "player.gd", "src/player.gd"))
                .isEqualTo("src/player.gd");
    }

    @Test
    void rebaseBaseId_leavesClassNameIdUntouched() {
        assertThat(GdscriptMemberIds.rebaseBaseId("Player", "player.gd", "src/player.gd"))
                .isEqualTo("Player");
    }

    @Test
    void rebaseBaseId_nullBaseId_returnsNull() {
        assertThat(GdscriptMemberIds.rebaseBaseId(null, "player.gd", "src/player.gd")).isNull();
    }

    @Test
    void rebaseBaseId_blankRelPath_returnsInputUnchanged() {
        assertThat(GdscriptMemberIds.rebaseBaseId("player.gd", "player.gd", ""))
                .isEqualTo("player.gd");
    }

    // ------------------------------------------------------------------ typeId

    @Test
    void typeId_isTheBaseId() {
        assertThat(GdscriptMemberIds.typeId("Player")).isEqualTo("Player");
    }

    // ------------------------------------------------------------------ funcId

    @Test
    void funcId_buildsBaseIdNameParams() {
        assertThat(GdscriptMemberIds.funcId("Player", "move", "dir")).isEqualTo("Player.move(dir)");
    }

    @Test
    void funcId_emptyParamText() {
        assertThat(GdscriptMemberIds.funcId("Player", "move", "")).isEqualTo("Player.move()");
    }

    // ------------------------------------------------------------------ paramText

    @Test
    void paramText_singleParam() {
        assertThat(GdscriptMemberIds.paramText("func move(dir):")).isEqualTo("dir");
    }

    @Test
    void paramText_typedParamsWithDefault() {
        assertThat(GdscriptMemberIds.paramText("func move(dir: Vector2, speed: float = 100):"))
                .isEqualTo("dir: Vector2, speed: float = 100");
    }

    @Test
    void paramText_nestedBracketsStay() {
        assertThat(GdscriptMemberIds.paramText("func a(x: Array[Enemy]):")).isEqualTo("x: Array[Enemy]");
    }

    @Test
    void paramText_noParens_returnsEmpty() {
        assertThat(GdscriptMemberIds.paramText("no parens")).isEmpty();
    }

    @Test
    void paramText_null_returnsEmpty() {
        assertThat(GdscriptMemberIds.paramText(null)).isEmpty();
    }

    @Test
    void paramText_collapsesWhitespaceRuns() {
        assertThat(GdscriptMemberIds.paramText("func  a( x ,\n  y ) :")).isEqualTo("x , y");
    }
}
