package de.spraener.prjxp.lpvisualbasic.syntax;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class VisualBasicMemberIdsTest {

    @Test
    public void keepsBareNameForUniqueMember() {
        assertThat(VisualBasicMemberIds.idNames(List.of("Foo")))
                .containsExactly("Foo");
    }

    @Test
    public void returnsEmptyListForNoMembers() {
        assertThat(VisualBasicMemberIds.idNames(List.of())).isEmpty();
    }

    @Test
    public void assignsOverloadSuffixesCaseInsensitivelyInDeclarationOrder() {
        assertThat(VisualBasicMemberIds.idNames(List.of("Foo", "foo")))
                .containsExactly("Foo.overload1", "foo.overload2");
    }

    @Test
    public void keepsBareNameForMembersOutsideOverloadGroups() {
        assertThat(VisualBasicMemberIds.idNames(List.of("Foo", "Bar", "foo")))
                .containsExactly("Foo.overload1", "Bar", "foo.overload2");
    }

    @Test
    public void parentIdWithoutContainerIsTheModuleName() {
        assertThat(VisualBasicMemberIds.parentId("M", null)).isEqualTo("M");
    }

    @Test
    public void parentIdWithContainerIsModuleDotContainer() {
        assertThat(VisualBasicMemberIds.parentId("M", "X")).isEqualTo("M.X");
    }
}
