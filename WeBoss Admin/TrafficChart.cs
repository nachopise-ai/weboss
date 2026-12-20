using System.Globalization;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Shapes;

namespace WeBossAdmin;

public sealed class TrafficChart : Canvas
{
    private static readonly CultureInfo Spanish = CultureInfo.GetCultureInfo("es-ES");
    private IReadOnlyList<(DateOnly Day, long Bytes)> days = [];
    private bool hasData;

    public TrafficChart()
    {
        Background = Brushes.Transparent;
        ClipToBounds = true;
        SizeChanged += (_, _) => Draw();
    }

    public void SetData(IReadOnlyList<(DateOnly Day, long Bytes)> traffic, bool available)
    {
        days = traffic;
        hasData = available;
        Draw();
    }

    private void Draw()
    {
        Children.Clear();
        double width = ActualWidth, height = ActualHeight;
        if (width < 160 || height < 60) return;
        const double inset = 61, top = 12;
        double baseY = height - 28, plotWidth = width - inset - 8;
        var peak = Math.Max(1, days.Select(day => day.Bytes).DefaultIfEmpty().Max());
        var power = Math.Pow(10, Math.Floor(Math.Log10(peak)));
        var limit = Math.Ceiling(peak / power) * power;
        for (var line = 0; line < 4; line++)
        {
            var y = top + (baseY - top) * line / 3;
            Children.Add(new Line
            {
                X1 = inset, X2 = width - 8, Y1 = y, Y2 = y,
                Stroke = ColorBrush("#39D7E4FA"), StrokeThickness = 1,
                StrokeDashArray = new DoubleCollection([3, 4]), IsHitTestVisible = false
            });
            if (hasData) AddLabel(BytesLabel(limit * (3 - line) / 3), 0, y - 9);
        }

        if (!hasData || days.Count == 0)
        {
            var message = AddLabel("El gráfico aparecerá cuando haya tráfico registrado.", inset, baseY / 2 - 9);
            message.Width = plotWidth;
            message.TextAlignment = TextAlignment.Center;
            return;
        }

        var spacing = plotWidth / days.Count;
        for (var i = 0; i < days.Count; i++)
        {
            var (day, bytes) = days[i];
            var barWidth = Math.Min(36, spacing * .47);
            var barHeight = Math.Max(2, (baseY - top) * bytes / limit);
            var bar = new Rectangle
            {
                Width = barWidth, Height = barHeight, RadiusX = 7, RadiusY = 7,
                Fill = new LinearGradientBrush(
                    i == days.Count - 1 ? Color.FromRgb(161, 222, 255) : Color.FromArgb(205, 139, 161, 194),
                    i == days.Count - 1 ? Color.FromRgb(79, 132, 246) : Color.FromArgb(135, 92, 111, 151), 90),
                ToolTip = $"{day.ToString("ddd d MMM", Spanish)} · {BytesLabel(bytes)}"
            };
            SetLeft(bar, inset + spacing * (i + .5) - barWidth / 2);
            SetTop(bar, baseY - barHeight);
            Children.Add(bar);
            var label = AddLabel(day.ToString("ddd d", Spanish), inset + spacing * i, baseY + 6);
            label.Width = spacing;
            label.TextAlignment = TextAlignment.Center;
        }
    }

    private TextBlock AddLabel(string value, double x, double y)
    {
        var label = new TextBlock
        {
            Text = value, Foreground = ColorBrush("#D8DFEC"), FontSize = 11,
            TextWrapping = TextWrapping.NoWrap, IsHitTestVisible = false
        };
        SetLeft(label, x);
        SetTop(label, y);
        Children.Add(label);
        return label;
    }

    private static string BytesLabel(double bytes) => bytes >= 1_000_000 ? $"{bytes / 1_000_000:0.#} MB"
        : bytes >= 1000 ? $"{bytes / 1000:0.#} KB" : $"{bytes:0} B";
    private static SolidColorBrush ColorBrush(string value) => new((Color)ColorConverter.ConvertFromString(value));
}
