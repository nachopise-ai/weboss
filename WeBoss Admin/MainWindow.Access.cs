using System.IO;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;

namespace WeBossAdmin;

public partial class MainWindow
{
    private Guid? issuedFor;

    private bool CanManageAccess => !preview && reference != null && accessToken != null;

    private void ResetAccessSection()
    {
        AccessRequests.ItemsSource = null;
        ClearAccessCode();
        AccessStatus.Text = preview
            ? "La gestión de acceso está desactivada en la vista previa."
            : "Conecta Supabase para consultar las solicitudes.";
    }

    private void ClearAccessCode()
    {
        issuedFor = null;
        AccessCode.Text = "";
        AccessCodeDetail.Text = "";
        AccessCodePanel.Visibility = Visibility.Collapsed;
    }

    private void UpdateAccessControls(bool busy)
    {
        var available = !busy && CanManageAccess;
        var request = AccessRequests.SelectedItem as AccessRequest;
        AccessRequests.IsEnabled = AccessRefresh.IsEnabled = AccessCopy.IsEnabled = available;
        AccessApprove.IsEnabled = available && request?.State is "pending" or "approved" or "expired" or "rejected";
        AccessReject.IsEnabled = available && request?.State is "pending" or "approved" or "expired" or "admitted";
        AccessApprove.Content = request?.State switch
        {
            "approved" or "expired" => "Regenerar código",
            "rejected" => "Reconsiderar y generar código",
            _ => "Aprobar y generar código"
        };
        AccessReject.Content = request?.State switch
        {
            "admitted" => "Retirar acceso",
            "approved" or "expired" => "Revocar aprobación",
            _ => "Rechazar"
        };
        if (available && AccessRequests.ItemsSource == null)
            AccessStatus.Text = "Pulsa Actualizar lista para consultar las solicitudes.";
    }

    private void SelectAccessRequest(object sender, SelectionChangedEventArgs args) =>
        UpdateAccessControls(!ConnectButton.IsEnabled);

    private bool MatchesAccessConnection()
    {
        if (!CanManageAccess) return false;
        if (string.Equals(ProjectRef.Text.Trim(), reference, StringComparison.OrdinalIgnoreCase)) return true;
        AccessStatus.Text = "Conecta el nuevo proyecto antes de gestionar sus solicitudes.";
        return false;
    }

    private async void RefreshAccess(object sender, RoutedEventArgs args)
    {
        if (!MatchesAccessConnection()) return;
        SetBusy(true);
        try { await LoadAccessRequestsAsync(); }
        finally { SetBusy(false); }
    }

    private async Task LoadAccessRequestsAsync()
    {
        AccessStatus.Text = "Consultando solicitudes…";
        try
        {
            var row = await SupabaseApi.QueryAsync(reference!, accessToken!, "select friends_private.access_list() as requests");
            var selectedId = (AccessRequests.SelectedItem as AccessRequest)?.Id;
            var requests = row.GetProperty("requests").EnumerateArray().Select(AccessRequest.FromJson).ToArray();
            if (issuedFor is Guid accountId && !requests.Any(request => request.Id == accountId && request.State == "approved"))
                ClearAccessCode();
            AccessRequests.ItemsSource = requests;
            AccessRequests.SelectedItem = requests.FirstOrDefault(request => request.Id == selectedId);
            AccessStatus.Text = requests.Length == 0 ? "No hay solicitudes de acceso." : $"Solicitudes de acceso · {requests.Length}";
        }
        catch (Exception failure)
        {
            AccessRequests.ItemsSource = Array.Empty<AccessRequest>();
            AccessStatus.Text = $"No se pudo actualizar la lista. {SupabaseApi.FailureText(failure)}";
        }
    }

    private async void ApproveAccess(object sender, RoutedEventArgs args) => await DecideAccessAsync(true);
    private async void RejectAccess(object sender, RoutedEventArgs args) => await DecideAccessAsync(false);

    private async Task DecideAccessAsync(bool approve)
    {
        if (!MatchesAccessConnection() || AccessRequests.SelectedItem is not AccessRequest request) return;
        if (!(approve ? AccessApprove : AccessReject).IsEnabled) return;
        if (approve && request.State == "approved" &&
            MessageBox.Show(this, $"El código anterior de {request.Name} quedará invalidado. ¿Generar otro?",
                "Regenerar código", MessageBoxButton.YesNo, MessageBoxImage.Question) != MessageBoxResult.Yes) return;
        if (!approve && request.State == "admitted" &&
            MessageBox.Show(this, $"¿Retirar a {request.Name} el acceso a Amigos?",
                "Retirar acceso", MessageBoxButton.YesNo, MessageBoxImage.Question) != MessageBoxResult.Yes) return;

        ClearAccessCode();
        SetBusy(true);
        try
        {
            var decision = approve ? "true" : "false";
            var row = await SupabaseApi.QueryAsync(reference!, accessToken!,
                $"select friends_private.access_decide('{request.Id:D}'::uuid, {decision}) as result");
            var result = row.GetProperty("result");
            if (result.ValueKind != JsonValueKind.Object) throw new InvalidDataException();
            if (approve)
            {
                var code = result.GetProperty("code").GetString();
                var expiresAt = result.GetProperty("expires_at").GetDateTimeOffset();
                if (code is not { Length: 6 } || !code.All(char.IsAsciiDigit)) throw new InvalidDataException();
                AccessCodeDetail.Text = $"Código de un solo uso para {request.Name} ({request.Email}). Caduca el {expiresAt.ToLocalTime():g}. Envíalo manualmente.";
                issuedFor = request.Id;
                AccessCode.Text = code;
                AccessCodePanel.Visibility = Visibility.Visible;
            }
            await LoadAccessRequestsAsync();
        }
        catch (Exception failure)
        {
            await LoadAccessRequestsAsync();
            AccessStatus.Text = $"No se pudo confirmar la operación. {SupabaseApi.FailureText(failure)}";
        }
        finally { SetBusy(false); }
    }

    private void CopyAccessCode(object sender, RoutedEventArgs args)
    {
        if (!MatchesAccessConnection() || string.IsNullOrWhiteSpace(AccessCode.Text)) return;
        try
        {
            Clipboard.SetText(AccessCode.Text);
            AccessStatus.Text = "Código copiado al portapapeles.";
        }
        catch (System.Runtime.InteropServices.ExternalException)
        {
            AccessStatus.Text = "No se pudo copiar el código. Puedes seleccionarlo y copiarlo desde el campo.";
        }
    }

    private sealed record AccessRequest(Guid Id, string Name, string Email, string State, DateTimeOffset RequestedAt)
    {
        public string Detail => $"{State switch
        {
            "pending" => "Pendiente",
            "approved" => "Aprobada",
            "rejected" => "Rechazada",
            "expired" => "Código caducado",
            "admitted" or "redeemed" => "Acceso activo",
            _ => State
        }} · {RequestedAt.ToLocalTime():g}";

        public static AccessRequest FromJson(JsonElement value) => new(
            value.GetProperty("user_id").GetGuid(),
            value.GetProperty("name").GetString() ?? "Sin nombre",
            value.GetProperty("email").GetString() ?? "",
            value.GetProperty("state").GetString() ?? "",
            value.GetProperty("requested_at").GetDateTimeOffset());
    }
}
