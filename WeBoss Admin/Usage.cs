using System.Globalization;
using System.Text.Json;

namespace WeBossAdmin;

internal sealed class Usage
{
    private readonly UsageRow[] entries;
    private readonly int days;
    public string Mode { get; }
    public bool HasData => entries.Length > 0;
    public long Bytes => entries.Sum(row => row.Bytes);
    public long Calls => entries.Sum(row => row.Calls);
    public double ProjectedPercent => ProjectedBytes(Mode) / 50_000_000d;
    public IReadOnlyList<(DateOnly Day, long Bytes)> LastWeek()
    {
        var today = DateOnly.FromDateTime(DateTime.UtcNow);
        return Enumerable.Range(-6, 7).Select(offset =>
        {
            var date = today.AddDays(offset);
            return (date, entries.Where(row => row.Day == date).Sum(row => row.Bytes));
        }).ToArray();
    }

    public Usage(JsonElement data)
    {
        Mode = data.GetProperty("mode").GetString() ?? "live";
        entries = data.GetProperty("usage").EnumerateArray().Select(row => new UsageRow(
            DateOnly.Parse(row.GetProperty("day").GetString()!, CultureInfo.InvariantCulture),
            row.GetProperty("operation").GetString()!,
            row.GetProperty("bytes").GetInt64(),
            row.GetProperty("calls").GetInt64())).ToArray();
        days = !HasData ? 0 : Math.Clamp(
            DateOnly.FromDateTime(DateTime.UtcNow).DayNumber - entries.Min(row => row.Day).DayNumber + 1, 1, 30);
    }

    public string Recommendation(double highest)
    {
        if (ProjectedPercent >= 80) return "Sugerencia · Ahorro. El tráfico social estimado se acerca al límite.";
        if (ProjectedPercent >= 50) return "Sugerencia · Equilibrado. Baja la frecuencia manteniendo el estado de conexión.";
        if (highest >= 60) return "Revisa el tamaño de la base o la lectura oficial. Los escenarios solo reducen consultas futuras de Amigos.";
        return HasData
            ? "Sugerencia · Al instante. El tráfico social medido deja margen."
            : "Las estimaciones aparecerán cuando WeBoss envíe actividad.";
    }

    public string Scenario(string proposed) => HasData
        ? $"{ProjectedBytes(proposed) / 1_000_000d:0.00} MB en 30 días · estimación"
        : "Pendiente de datos";

    private double ProjectedBytes(string proposed)
    {
        if (!HasData) return 0;
        var (listNow, pingNow) = Intervals(Mode);
        var (listNew, pingNew) = Intervals(proposed);
        return entries.Sum(row => row.Bytes * (row.Operation switch
        {
            "overview" => listNow / listNew,
            "presence" => pingNow / pingNew,
            _ => 1d
        })) * 30 / days;
    }

    private static (double List, double Presence) Intervals(string mode) => mode switch
    {
        "balanced" => (20, 30),
        "saver" => (30, 40),
        _ => (10, 20)
    };
    public static string ModeName(string mode) => mode switch
    {
        "balanced" => "Equilibrado",
        "saver" => "Ahorro",
        _ => "Al instante"
    };
    private sealed record UsageRow(DateOnly Day, string Operation, long Bytes, long Calls);
}
