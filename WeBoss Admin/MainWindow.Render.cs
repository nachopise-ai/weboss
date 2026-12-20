using System.Globalization;
using System.Text.Json;
using System.Windows.Media;

namespace WeBossAdmin;

public partial class MainWindow
{
    private void Render(JsonElement data)
    {
        string Number(string key) => data.GetProperty(key).GetInt64().ToString("N0");
        Registered.Text = Number("registered");
        Online.Text = Number("online");
        Connections.Text = $"{Number("friendships")} amistades · {Number("pending")} pendientes";
        Shared.Text = $"{Number("wrapped_shared")} Wrapped compartidos";
        var dbBytes = data.GetProperty("database_bytes").GetInt64();
        var dbPercent = dbBytes / 5_000_000d;
        DbValue.Text = $"{dbPercent:0.#} %";
        DbProgress.Value = Math.Clamp(dbPercent, 0, 100);
        DbNote.Text = $"{dbBytes / 1_000_000d:0.0} MB de 500 MB";
        var usage = new Usage(data);
        Chart.SetData(usage.LastWeek(), usage.HasData);
        ChartCaption.Text = preview
            ? "Datos de ejemplo de los últimos 7 días"
            : "Respuestas de Amigos durante los últimos 7 días";
        ActiveMode.Text = $"Actual · {Usage.ModeName(usage.Mode)}";
        EgressValue.Text = usage.HasData ? $"{usage.Bytes / 50_000_000d:0.##} %" : "—";
        EgressProgress.Value = Math.Clamp(usage.Bytes / 50_000_000d, 0, 100);
        EgressNote.Text = usage.HasData
            ? $"{usage.Bytes / 1_000_000d:0.00} MB en 30 días"
            : "A la espera del tráfico de Amigos";

        double officialPercent = 0;
        if (!preview && official is { } reading)
        {
            var fresh = (DateTime.Now - reading.At).TotalDays <= 7;
            officialPercent = fresh ? reading.Gigabytes * 20 : 0;
            OfficialNote.Text = $"{reading.Gigabytes:0.###} GB de 5 GB · {reading.At:dd/MM HH:mm}" +
                (fresh ? " · lectura manual" : " · actualiza la lectura");
        }
        else
        {
            if (!OfficialInput.IsKeyboardFocusWithin) OfficialInput.Clear();
            OfficialNote.Text = "Puedes copiar la cifra de la página Uso de Supabase.";
        }
        var highest = Math.Max(dbPercent, Math.Max(officialPercent, usage.ProjectedPercent));
        var severity = highest >= 95 ? "Muy cerca del límite"
            : highest >= 80 ? "Cuota alta" : highest >= 60 ? "Vigila la cuota" : "Sin alertas de cuota";
        Alert.Text = $"{severity} · {usage.Calls:N0} respuestas medidas en 30 días. " +
            "La cifra de Amigos excluye Auth, cabeceras y otros proyectos.";
        Alert.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString(
            highest >= 95 ? "#FF879F" : highest >= 60 ? "#FFD19B" : "#CCF2E4"));
        Recommendation.Text = usage.Recommendation(highest);
        LiveEstimate.Text = usage.Scenario("live");
        BalancedEstimate.Text = usage.Scenario("balanced");
        SaverEstimate.Text = usage.Scenario("saver");

        var profiles = data.GetProperty("profiles").EnumerateArray().Select(profile => new ProfileRow(
            profile.GetProperty("name").GetString()!, profile.GetProperty("id").GetString()!,
            profile.GetProperty("registered_at").GetDateTimeOffset().ToLocalTime().ToString("dd MMM yyyy", CultureInfo.GetCultureInfo("es-ES")),
            profile.GetProperty("online").GetBoolean() ? "En línea" : "Desconectado")).ToArray();
        Profiles.ItemsSource = profiles;
        ProfileNote.Text = profiles.Length == 0 ? "Todavía no hay perfiles de Amigos." : "Nombre · ID · alta de la cuenta · estado";
    }

    private sealed record ProfileRow(string Name, string Id, string Registration, string Status);
}
