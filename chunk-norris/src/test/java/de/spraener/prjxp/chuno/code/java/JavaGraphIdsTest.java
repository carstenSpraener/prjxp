package de.spraener.prjxp.chuno.code.java;

import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.type.ArrayType;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.PrimitiveType;
import com.github.javaparser.ast.type.Type;
import com.github.javaparser.ast.type.UnionType;
import com.github.javaparser.ast.type.VarType;
import com.github.javaparser.ast.type.VoidType;
import com.github.javaparser.ast.type.WildcardType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JavaGraphIdsTest {

    private final JavaFQNamesMapper mapper = new JavaFQNamesMapper(new JavaParserFactory());

    @Test
    void typeIdReturnsTheFqnUnchanged() {
        assertThat(JavaGraphIds.typeId("com.example.Foo")).isEqualTo("com.example.Foo");
    }

    @Test
    void methodIdJoinsTypeFqnNameAndParamFqns() {
        assertThat(JavaGraphIds.methodId("com.example.Foo", "bar", List.of("java.lang.String", "int")))
                .isEqualTo("com.example.Foo#bar(java.lang.String,int)");
    }

    @Test
    void rawTypeNameErasesGenericsToTheOuterType() {
        ClassOrInterfaceType list = new ClassOrInterfaceType("List");
        list.setTypeArguments(new ClassOrInterfaceType("String"));

        assertThat(JavaGraphIds.rawTypeName(list)).isEqualTo("List");
    }

    @Test
    void rawTypeNameUnwrapsArraysToTheComponentType() {
        ArrayType array = new ArrayType(new ClassOrInterfaceType("String"));

        assertThat(JavaGraphIds.rawTypeName(array)).isEqualTo("String");
    }

    @Test
    void rawTypeNameReturnsPrimitiveAndVoidAsString() {
        assertThat(JavaGraphIds.rawTypeName(new PrimitiveType(PrimitiveType.Primitive.INT))).isEqualTo("int");
        assertThat(JavaGraphIds.rawTypeName(new VoidType())).isEqualTo("void");
    }

    @Test
    void rawTypeNameReturnsNullForVarWildcardAndNull() {
        assertThat(JavaGraphIds.rawTypeName(new VarType())).isNull();
        assertThat(JavaGraphIds.rawTypeName(new WildcardType())).isNull();
        assertThat(JavaGraphIds.rawTypeName(null)).isNull();
    }

    @Test
    void rawTypeNameFallsBackToTheSourceStringForExoticTypes() {
        // A union type is none of var/wildcard/class/array/primitive/void — the generic
        // fallback must return the source representation instead of null.
        UnionType union = new UnionType(new NodeList<>(
                new ClassOrInterfaceType("String"), new ClassOrInterfaceType("Integer")));

        assertThat(JavaGraphIds.rawTypeName(union)).isEqualTo(union.asString());
    }

    @Test
    void typeArgumentsReturnsFirstLevelArguments() {
        ClassOrInterfaceType map = new ClassOrInterfaceType("Map");
        map.setTypeArguments(new ClassOrInterfaceType("String"), new ClassOrInterfaceType("Integer"));

        assertThat(JavaGraphIds.typeArguments(map)).extracting(Type::asString)
                .containsExactly("String", "Integer");
    }

    @Test
    void typeArgumentsUnwrapsArraysAndHandlesNull() {
        // Array of a generic component: the dimension is unwrapped, the component's arguments are returned.
        ClassOrInterfaceType list = new ClassOrInterfaceType("List");
        list.setTypeArguments(new ClassOrInterfaceType("String"));
        ArrayType array = new ArrayType(list);

        assertThat(JavaGraphIds.typeArguments(array)).extracting(Type::asString).containsExactly("String");
        // Array of a non-generic component has no arguments at all.
        assertThat(JavaGraphIds.typeArguments(new ArrayType(new ClassOrInterfaceType("String")))).isEmpty();
        assertThat(JavaGraphIds.typeArguments(null)).isEmpty();
    }

    @Test
    void resolveTypeNamePrefersTheMapperResult() {
        assertThat(JavaGraphIds.resolveTypeName("Foo", mapper, "demo", List.of()))
                .isEqualTo("Foo");   // unknown name -> raw name fallback
        assertThat(JavaGraphIds.resolveTypeName("  ", mapper, "demo", List.of())).isNull();
        assertThat(JavaGraphIds.resolveTypeName((String) null, mapper, "demo", List.of())).isNull();
    }
}
