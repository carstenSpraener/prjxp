package de.spraener.prjxp.lpvisualbasic;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class VisualBasicSourceSkeletonizerTest {

    private final VisualBasicSourceSkeletonizer uut = new VisualBasicSourceSkeletonizer();

    @TempDir
    Path tempDir;

    @Test
    void supportsVisualBasicEndings() {
        assertThat(uut.supports(new File("Example.vb"), "vb")).isTrue();
        assertThat(uut.supports(new File("Example.bas"), "bas")).isTrue();
        assertThat(uut.supports(new File("Example.cls"), "cls")).isTrue();
        assertThat(uut.supports(new File("Example.frm"), "frm")).isTrue();
    }

    @Test
    void supportsIsCaseInsensitiveAndToleratesLeadingDot() {
        assertThat(uut.supports(new File("EXAMPLE.VB"), "VB")).isTrue();
        assertThat(uut.supports(new File("Example.vb"), ".vb")).isTrue();
    }

    @Test
    void doesNotSupportOtherEndings() {
        assertThat(uut.supports(new File("Example.java"), "java")).isFalse();
        assertThat(uut.supports(new File("Example.vb"), "java")).isFalse();
    }

    @Test
    void doesNotSupportWhenFileNameDoesNotMatchEnding() {
        assertThat(uut.supports(new File("Example.java"), "vb")).isFalse();
    }

    @Test
    void skeletonizeKeepsDeclarationsAndDropsBodies() throws Exception {
        Path file = tempDir.resolve("CustomerService.vb");
        Files.writeString(file, """
                Imports System

                Public Class CustomerService
                    Private counter As Integer

                    ''' <summary>
                    ''' Loads a customer.
                    ''' </summary>
                    Public Function LoadCustomer(id As Integer) As String
                        Dim secretSql = "SELECT * FROM CUSTOMER"
                        Return id.ToString()
                    End Function

                    Private Sub ResetCounter()
                        counter = 0
                    End Sub
                End Class
                """, StandardCharsets.UTF_8);

        String skeleton = uut.skeletonize(file.toFile());

        assertThat(skeleton)
                .contains("Imports System")
                .contains("Public Class CustomerService")
                .contains("Private counter As Integer")
                .contains("Public Function LoadCustomer(id As Integer) As String")
                .contains("Private Sub ResetCounter()")
                .contains("End Function")
                .contains("End Sub")
                .contains("End Class")
                .doesNotContain("SELECT * FROM CUSTOMER")
                .doesNotContain("Return id.ToString()")
                .doesNotContain("counter = 0");
    }

    @Test
    void skeletonizeStringDropsMemberBodiesAndReindentsEndMarkersToDeclarationIndent() {
        String skeleton = uut.skeletonize("""
                Public Class CustomerService
                    Public Function LoadCustomer(id As Integer) As String
                        Dim secretSql = "SELECT * FROM CUSTOMER"
                        Return id.ToString()
                            End Function
                End Class
                """);

        assertThat(skeleton)
                .contains("Public Function LoadCustomer(id As Integer) As String")
                .contains("    End Function")
                .contains("End Class")
                .doesNotContain("SELECT * FROM CUSTOMER")
                .doesNotContain("Return id.ToString()")
                .doesNotContain("            End Function");
    }

    @Test
    void skeletonizeStringHandlesPropertyAccessors() {
        String skeleton = uut.skeletonize("""
                Public Class Customer
                    Public Property Name As String
                        Get
                            Return name
                        End Get
                        Set
                            name = value
                        End Set
                    End Property
                End Class
                """);

        assertThat(skeleton)
                .contains("Public Property Name As String")
                .contains("End Property")
                .doesNotContain("Return name")
                .doesNotContain("name = value");
    }
}
