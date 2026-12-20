using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Threading;

namespace WeBossAdmin;

public partial class MainWindow : Window
{
    private readonly DispatcherTimer timer = new() { Interval = TimeSpan.FromMinutes(1) };
    private string? reference;
    private string? accessToken;
    private JsonElement? snapshot;
    private OfficialReading? official;
    private bool preview;

    public MainWindow()
    {
        InitializeComponent();
        timer.Tick += async (_, _) =>
        {
            if (!preview && reference != null && accessToken != null && ConnectButton.IsEnabled)
                await RefreshAsync(reference, accessToken);
        };
        timer.Start();
        Closed += (_, _) => timer.Stop();
        if (Environment.GetCommandLineArgs().Contains("--preview"))
            ShowPreview();
    }

    private async void Connect(object sender, RoutedEventArgs args)
    {
        var project = ProjectRef.Text.Trim().ToLowerInvariant();
        var token = Token.Password.Trim();
        if (!Regex.IsMatch(project, "^[a-z0-9]{20}$") || !Regex.IsMatch(token, "^sbp_[a-zA-Z0-9_-]+$"))
        {
            Status.Text = "Revisa la referencia de 20 caracteres y el token personal de Supabase.";
            return;
        }
        await RefreshAsync(project, token);
    }

    private async Task RefreshAsync(string project, string token)
    {
        SetBusy(true);
        try
        {
            Status.Text = "Consultando Supabase…";
            var row = await SupabaseApi.QueryAsync(project, token, "select friends_private.admin_snapshot() as snapshot");
            if (reference != project) official = null;
            if (reference != project || accessToken != token || preview) ResetAccessSection();
            reference = project;
            accessToken = token;
            snapshot = row.GetProperty("snapshot");
            preview = false;
            PreviewButton.Content = "Vista previa";
            ConnectionPanel.Visibility = Visibility.Collapsed;
            Render(snapshot.Value);
            Status.Text = $"Conectado · {project} · {DateTime.Now:HH:mm:ss}";
            if (MatchesAccessConnection()) await LoadAccessRequestsAsync();
        }
        catch (Exception failure)
        {
            reference = null;
            accessToken = null;
            ResetAccessSection();
            Status.Text = $"Sin conexión activa · {SupabaseApi.FailureText(failure)}";
            if (snapshot != null) Alert.Text = "Se muestran los últimos datos. Reconecta para actualizarlos.";
        }
        finally { SetBusy(false); }
    }

    private async void Apply(object sender, RoutedEventArgs args)
    {
        var mode = (sender as Button)?.Tag as string;
        var project = reference;
        var token = accessToken;
        if (preview || project == null || token == null || mode is not ("live" or "balanced" or "saver")) return;
        if (!string.Equals(ProjectRef.Text.Trim(), project, StringComparison.OrdinalIgnoreCase))
        {
            Status.Text = "Conecta el nuevo proyecto antes de cambiar su escenario.";
            return;
        }
        SetBusy(true);
        try
        {
            await SupabaseApi.ApplyAsync(project, token, mode);
            await RefreshAsync(project, token);
            if (reference != null) Status.Text = $"{Usage.ModeName(mode)} activado · WeBoss actualizará sus intervalos al recibir el ajuste.";
        }
        catch (Exception failure) { Status.Text = $"Cambio sin verificar · {SupabaseApi.FailureText(failure)}"; }
        finally { SetBusy(false); }
    }

    private void SaveOfficial(object sender, RoutedEventArgs args)
    {
        if (preview || reference == null || snapshot == null)
        {
            Status.Text = "Conecta el proyecto para anotar el tráfico oficial.";
            return;
        }
        if (!double.TryParse(OfficialInput.Text.Trim().Replace(',', '.'), NumberStyles.AllowDecimalPoint,
            CultureInfo.InvariantCulture, out var value) || !double.IsFinite(value) || value < 0)
        {
            Status.Text = "Escribe un número válido de GB.";
            return;
        }
        official = new OfficialReading(value, DateTime.Now);
        Render(snapshot.Value);
    }

    private void SetBusy(bool busy)
    {
        ConnectButton.IsEnabled = !busy;
        PreviewButton.IsEnabled = !busy;
        LiveButton.IsEnabled = BalancedButton.IsEnabled = SaverButton.IsEnabled = OfficialButton.IsEnabled =
            !busy && !preview && reference != null;
        UpdateAccessControls(busy);
    }

    private void OpenUsage(object sender, RoutedEventArgs args) => OpenBrowser("https://supabase.com/dashboard/org/_/usage");
    private void OpenTokens(object sender, RoutedEventArgs args) => OpenBrowser("https://supabase.com/dashboard/account/tokens");
    private static void OpenBrowser(string address) => Process.Start(new ProcessStartInfo(address) { UseShellExecute = true });

    private sealed record OfficialReading(double Gigabytes, DateTime At);
}
