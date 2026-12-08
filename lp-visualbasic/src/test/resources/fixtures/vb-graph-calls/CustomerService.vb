Public Class CustomerService
    Inherits BaseService
    Implements ILoader

    Private obj As Object

    Private Function Helper() As String
        Helper = "h"
    End Function

    Public Function Load(id As Integer) As String
        Dim c As New Customer()
        Me.Log("a")
        MyBase.Log("b")
        Helper()
        Reset()
        c.Save()
        With c
            .Save()
        End With
        Dim s As String = "Foo()"
        ' Save()  <- comment
        Return id.ToString()
    End Function

    Public Sub DoIt()
        obj.ToString()
        DoIt()
    End Sub

    Public Sub Over(x As Integer)
    End Sub
    Public Sub Over(x As String)
    End Sub
    Public Sub CallOver()
        Over(1)
    End Sub
End Class
