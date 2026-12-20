using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Text.Json;

namespace WeBossAdmin;

internal static class SupabaseApi
{
    private static readonly HttpClient Http = new(new HttpClientHandler { AllowAutoRedirect = false })
    {
        Timeout = TimeSpan.FromSeconds(16)
    };

    public static async Task ApplyAsync(string project, string token, string mode)
    {
        const string update = "update friends_private.client_policy set mode = ";
        var value = mode switch
        {
            "live" => "'live'",
            "balanced" => "'balanced'",
            "saver" => "'saver'",
            _ => throw new ArgumentOutOfRangeException(nameof(mode))
        };
        var row = await QueryAsync(project, token, update + value + " where singleton returning mode");
        if (row.GetProperty("mode").GetString() != mode) throw new InvalidDataException();
    }

    public static async Task<JsonElement> QueryAsync(string project, string token, string sql)
    {
        using var request = new HttpRequestMessage(HttpMethod.Post, $"https://api.supabase.com/v1/projects/{project}/database/query");
        request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);
        request.Content = JsonContent.Create(new { query = sql });
        using var result = await Http.SendAsync(request);
        var body = await result.Content.ReadAsStringAsync();
        if (!result.IsSuccessStatusCode)
        {
            if (body.Contains("friends_private", StringComparison.OrdinalIgnoreCase) &&
                (body.Contains("does not exist", StringComparison.OrdinalIgnoreCase) ||
                 body.Contains("42883") || body.Contains("3F000")))
                throw new InvalidOperationException("Falta instalar la migración del panel en ese proyecto.");
            throw new HttpRequestException("La consulta no se pudo completar.", null, result.StatusCode);
        }
        using var document = JsonDocument.Parse(body);
        if (document.RootElement.ValueKind != JsonValueKind.Array || document.RootElement.GetArrayLength() != 1)
            throw new InvalidDataException();
        return document.RootElement[0].Clone();
    }

    public static string FailureText(Exception failure) => failure switch
    {
        InvalidOperationException => failure.Message,
        HttpRequestException { StatusCode: HttpStatusCode.Unauthorized or HttpStatusCode.Forbidden }
            => "Supabase rechazó el token o sus permisos para este proyecto.",
        HttpRequestException { StatusCode: HttpStatusCode.NotFound } => "Supabase no encontró ese proyecto.",
        HttpRequestException { StatusCode: { } status } => $"Supabase respondió con el código {(int)status}.",
        TaskCanceledException => "Supabase tardó demasiado en responder.",
        HttpRequestException => "Comprueba la conexión de red.",
        _ => "No se pudieron leer los datos del proyecto."
    };
}
