using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace HomeNet.App;

/// <summary>The program's own icon when it is on this PC, otherwise a glyph for the kind of device it runs on.</summary>
static class AppIcons
{
    static readonly Dictionary<string, ImageSource?> Cache = [];

    public static FrameworkElement Get(AppState s, string app)
    {
        if (app.StartsWith("win:") && !Cache.ContainsKey(app)) Cache[app] = s.Store.GetMeta("path:" + app) is { } path ? Load(path) : null;
        if (Cache.GetValueOrDefault(app) is { } img) return new Image { Source = img, Width = 24, Height = 24, FlowDirection = FlowDirection.LeftToRight };
        var glyph = app == "" ? "\uE9CE" : app == "win:system" ? "\uE770" : app.StartsWith("win:") ? "\uE7F8" : "\uE8EA";
        return new TextBlock { Text = glyph, Width = 24, TextAlignment = TextAlignment.Center, Style = (Style)Application.Current.FindResource("Glyph") };
    }

    static ImageSource? Load(string path)
    {
        try
        {
            if (path.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
            {
                using var icon = System.Drawing.Icon.ExtractAssociatedIcon(path);
                if (icon == null) return null;
                var b = Imaging.CreateBitmapSourceFromHIcon(icon.Handle, Int32Rect.Empty, BitmapSizeOptions.FromEmptyOptions());
                b.Freeze();
                return b;
            }
            // Store logos exist only with a size in the name: Logo.scale-200.png.
            if (!File.Exists(path)) path = Directory.EnumerateFiles(Path.GetDirectoryName(path)!, Path.GetFileNameWithoutExtension(path) + ".*png").FirstOrDefault() ?? "";
            if (path == "") return null;
            var i = new BitmapImage();
            i.BeginInit(); i.CacheOption = BitmapCacheOption.OnLoad; i.DecodePixelWidth = 48; i.UriSource = new Uri(path); i.EndInit(); i.Freeze();
            return i;
        }
        catch (Exception) { return null; }
    }
}
