using System.Text.Json;
using System.Windows;
using System.Windows.Controls;

namespace WeBossAdmin;

public partial class MainWindow
{
    private void GoToSection(object sender, RoutedEventArgs args)
    {
        switch ((sender as Button)?.Tag as string)
        {
            case "overview": DashboardScroll.ScrollToTop(); break;
            case "scenarios": ScenariosSection.BringIntoView(); break;
            case "profiles": ProfilesSection.BringIntoView(); break;
            case "access": AccessSection.BringIntoView(); break;
        }
    }

    private void ToggleConnection(object sender, RoutedEventArgs args)
    {
        ConnectionPanel.Visibility = ConnectionPanel.Visibility == Visibility.Visible
            ? Visibility.Collapsed : Visibility.Visible;
        if (ConnectionPanel.Visibility == Visibility.Visible)
        {
            DashboardScroll.ScrollToTop();
            ProjectRef.Focus();
        }
    }

    private void TogglePreview(object sender, RoutedEventArgs args)
    {
        if (!preview)
        {
            ShowPreview();
            return;
        }
        preview = false;
        PreviewButton.Content = "Vista previa";
        if (snapshot is { } existing)
        {
            Render(existing);
            Status.Text = reference == null ? "Últimos datos · proyecto desconectado" : $"Conectado · {reference}";
        }
        else
        {
            Registered.Text = Online.Text = DbValue.Text = EgressValue.Text = "—";
            Connections.Text = "Amigos y solicitudes";
            Shared.Text = "Wrapped compartidos";
            DbNote.Text = "De 500 MB";
            EgressNote.Text = "Frente a 5 GB";
            DbProgress.Value = EgressProgress.Value = 0;
            Alert.Text = "Conecta Supabase para ver avisos de uso.";
            ChartCaption.Text = "Respuestas de Amigos durante los últimos 7 días";
            Chart.SetData([], false);
            ActiveMode.Text = "";
            LiveEstimate.Text = BalancedEstimate.Text = SaverEstimate.Text = "—";
            Recommendation.Text = "Compara la frecuencia y el consumo previsto de cada escenario.";
            Status.Text = "Sin proyecto conectado";
            Profiles.ItemsSource = null;
            ProfileNote.Text = "Los perfiles aparecerán aquí al conectar.";
        }
        SetBusy(false);
    }

    private void ShowPreview()
    {
        preview = true;
        ResetAccessSection();
        PreviewButton.Content = "Salir de vista previa";
        Status.Text = "Vista previa · datos de ejemplo";
        var today = DateOnly.FromDateTime(DateTime.UtcNow);
        long[] volumes = [8_100_000, 13_800_000, 10_600_000, 21_900_000, 17_200_000, 6_700_000, 12_400_000];
        var activities = volumes.SelectMany((bytes, index) => new[]
        {
            new { day = today.AddDays(index - 6), operation = "overview", bytes = bytes * 7 / 8, calls = bytes / 4600 },
            new { day = today.AddDays(index - 6), operation = "presence", bytes = bytes / 8, calls = bytes / 2850 }
        });
        Render(JsonSerializer.SerializeToElement(new
        {
            database_bytes = 48_500_000,
            registered = 11,
            online = 4,
            pending = 2,
            friendships = 16,
            wrapped_shared = 6,
            mode = "live",
            usage = activities,
            profiles = new[] {
                new { name = "Nora", id = "1600000001", online = true, registered_at = DateTimeOffset.Now.AddDays(-1) },
                new { name = "Alex", id = "1600000002", online = false, registered_at = DateTimeOffset.Now.AddDays(-2) },
                new { name = "Dani", id = "1600000003", online = true, registered_at = DateTimeOffset.Now.AddDays(-3) }
            }
        }));
        DashboardScroll.ScrollToTop();
        SetBusy(false);
    }
}
