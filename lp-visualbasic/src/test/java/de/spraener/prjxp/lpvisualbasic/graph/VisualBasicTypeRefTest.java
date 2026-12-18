package de.spraener.prjxp.lpvisualbasic.graph;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class VisualBasicTypeRefTest {

    @Test
    public void parsesBareName() {
        VisualBasicTypeRef ref = VisualBasicTypeRef.parse("BaseService");

        assertThat(ref.simpleName()).isEqualTo("BaseService");
        assertThat(ref.genericArgs()).isEmpty();
        assertThat(ref.isArray()).isFalse();
    }

    @Test
    public void cutsSimpleNameAtLastDot() {
        assertThat(VisualBasicTypeRef.parse("My.Ns.ILoader").simpleName()).isEqualTo("ILoader");
    }

    @Test
    public void stripsLeadingNewKeyword() {
        VisualBasicTypeRef ref = VisualBasicTypeRef.parse("New Customer");

        assertThat(ref.simpleName()).isEqualTo("Customer");
        assertThat(ref.isArray()).isFalse();
    }

    @Test
    public void doesNotStripNewWhenPartOfTheIdentifier() {
        assertThat(VisualBasicTypeRef.parse("NewCustomer").simpleName()).isEqualTo("NewCustomer");
    }

    @Test
    public void stripsTrailingNullableQuestionMark() {
        assertThat(VisualBasicTypeRef.parse("Integer?").simpleName()).isEqualTo("Integer");
    }

    @Test
    public void detectsEmptyParensAsArray() {
        VisualBasicTypeRef ref = VisualBasicTypeRef.parse("Customer()");

        assertThat(ref.simpleName()).isEqualTo("Customer");
        assertThat(ref.isArray()).isTrue();
    }

    @Test
    public void detectsCommaOnlyParensAsArray() {
        VisualBasicTypeRef ref = VisualBasicTypeRef.parse("Customer(,)");

        assertThat(ref.simpleName()).isEqualTo("Customer");
        assertThat(ref.isArray()).isTrue();
    }

    @Test
    public void parsesGenericArgs() {
        VisualBasicTypeRef ref = VisualBasicTypeRef.parse("List(Of Customer)");

        assertThat(ref.simpleName()).isEqualTo("List");
        assertThat(ref.genericArgs()).containsExactly("Customer");
        assertThat(ref.isArray()).isFalse();
    }

    @Test
    public void parsesMultipleGenericArgs() {
        VisualBasicTypeRef ref = VisualBasicTypeRef.parse("Dictionary(Of String, Integer)");

        assertThat(ref.simpleName()).isEqualTo("Dictionary");
        assertThat(ref.genericArgs()).containsExactly("String", "Integer");
    }

    @Test
    public void parsesNestedGenericArgs() {
        VisualBasicTypeRef ref = VisualBasicTypeRef.parse("List(Of Dictionary(Of String, Integer))");

        assertThat(ref.simpleName()).isEqualTo("List");
        assertThat(ref.genericArgs()).containsExactly("Dictionary(Of String, Integer)");
    }

    @Test
    public void parsesGenericArray() {
        VisualBasicTypeRef ref = VisualBasicTypeRef.parse("List(Of Customer)()");

        assertThat(ref.simpleName()).isEqualTo("List");
        assertThat(ref.genericArgs()).containsExactly("Customer");
        assertThat(ref.isArray()).isTrue();
    }

    @Test
    public void ofKeywordIsCaseInsensitive() {
        VisualBasicTypeRef ref = VisualBasicTypeRef.parse("list(of customer)");

        assertThat(ref.simpleName()).isEqualTo("list");
        assertThat(ref.genericArgs()).containsExactly("customer");
    }

    @Test
    public void blankInputYieldsNullSimpleName() {
        assertThat(VisualBasicTypeRef.parse(null).simpleName()).isNull();
        assertThat(VisualBasicTypeRef.parse("   ").simpleName()).isNull();
        assertThat(VisualBasicTypeRef.parse("New").simpleName()).isNull();
    }

    @Test
    public void parseNeverThrowsOnGarbage() {
        assertThat(VisualBasicTypeRef.parse(")").simpleName()).isEqualTo(")");
        assertThat(VisualBasicTypeRef.parse("(Of").simpleName()).isEqualTo("(Of");
    }
}
