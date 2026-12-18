Class CustomerService
    Inherits BaseService
    Implements ILoader

    Private counter As Integer
    Private cache As BaseService

    Function LoadCustomer(id As Integer) As String
        cache.Log("x")
        Return "customer"
    End Function

    Private Sub ResetCounter()
        counter = 0
        Me.ResetCounter()
    End Sub

    Public Function Load(id As Integer) As CustomerService
        Return Me
    End Function
End Class
