using System.Globalization;
using System.Windows;
using System.Windows.Automation.Peers;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using HomeNet.Core;
using Point = System.Windows.Point;

namespace HomeNet.App;

/// <summary>Columns of total usage over time. One series, so one colour and no legend.</summary>
public sealed class Chart : FrameworkElement
{
    Report? _r; Text? _t; bool _dark; int _hover = -1;
    readonly ToolTip _tip = new() { Placement = System.Windows.Controls.Primitives.PlacementMode.Relative };
    const double AxisW = 64, AxisH = 24, Top = 10;

    public Chart()
    {
        FlowDirection = FlowDirection.LeftToRight; // time direction is handled below, text must not be mirrored
        _tip.PlacementTarget = this;
        MouseMove += (_, e) => Hover(Index(e.GetPosition(this)));
        MouseLeave += (_, _) => Hover(-1);
    }

    public void Show(Report r, Text t, bool dark)
    {
        (_r, _t, _dark) = (r, t, dark);
        System.Windows.Automation.AutomationProperties.SetName(this, t["chart"] + " " + t.Size(r.Total.Total));
        Hover(-1); InvalidateVisual();
    }
    protected override AutomationPeer OnCreateAutomationPeer() => new FrameworkElementAutomationPeer(this);

    static Brush B(string hex) { var b = new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex)); b.Freeze(); return b; }
    double PlotLeft => _t!.Rtl ? 0 : AxisW;
    double PlotW => Math.Max(1, ActualWidth - AxisW);
    double Slot => PlotW / _r!.Series.Count;
    double SlotX(int i) => PlotLeft + (_t!.Rtl ? _r!.Series.Count - 1 - i : i) * Slot;

    int Index(Point p)
    {
        if (_r == null || _r.Series.Count == 0 || p.X < PlotLeft || p.X >= PlotLeft + PlotW || p.Y > ActualHeight - AxisH) return -1;
        var i = Math.Clamp((int)((p.X - PlotLeft) / Slot), 0, _r.Series.Count - 1);
        return _t!.Rtl ? _r.Series.Count - 1 - i : i;
    }

    void Hover(int i)
    {
        if (i == _hover) return;
        _hover = i; InvalidateVisual();
        _tip.IsOpen = false;
        if (i < 0) return;
        var p = _r!.Series[i];
        _tip.FlowDirection = _t!.Rtl ? FlowDirection.RightToLeft : FlowDirection.LeftToRight;
        _tip.Content = $"{Label(p.Start, _r.Step, _t, true)}\n{_t.Size(p.Bytes.Total)}\n{_t["download"]} {_t.Size(p.Bytes.Rx)} · {_t["upload"]} {_t.Size(p.Bytes.Tx)}";
        _tip.HorizontalOffset = SlotX(i) + Slot + 6; _tip.VerticalOffset = 8;
        _tip.IsOpen = true;
    }

    public static string Label(DateTime d, Step s, Text t, bool full) => s switch
    {
        Step.Hour => d.ToString("HH:mm", CultureInfo.InvariantCulture),
        Step.Day => d.ToString(full ? "dddd d MMMM" : "d/M", t.Culture),
        _ => d.ToString(full ? "MMMM yyyy" : "MMM", t.Culture)
    };

    /// <summary>A round step in the unit shown, so ticks read 0 / 2 / 4 GB.</summary>
    static double NiceStep(double max, double k)
    {
        var unit = 1.0;
        while (max / unit >= k) unit *= k;
        var raw = max / unit / 4;
        var mag = Math.Pow(10, Math.Floor(Math.Log10(raw)));
        return new[] { 1, 2, 2.5, 5, 10 }.First(m => m * mag >= raw - 1e-9) * mag * unit;
    }

    protected override void OnRender(DrawingContext dc)
    {
        dc.DrawRectangle(Brushes.Transparent, null, new Rect(RenderSize));
        if (_r == null || _t == null || _r.Series.Count == 0) return;
        Brush ink = B(_dark ? "#9c9c9c" : "#666666"), bar = B(_dark ? "#338ced" : "#257de0"), wash = B(_dark ? "#14FFFFFF" : "#0D000000");
        var grid = new Pen(B(_dark ? "#303030" : "#e7e7e7"), 1); grid.Freeze();
        var axis = new Pen(B(_dark ? "#474747" : "#c2c2c2"), 1); axis.Freeze();
        var dpi = VisualTreeHelper.GetDpi(this).PixelsPerDip;
        var face = new Typeface("Segoe UI");
        FormattedText Ft(string s) => new(s, _t.Culture, _t.Rtl ? FlowDirection.RightToLeft : FlowDirection.LeftToRight, face, 11, ink, dpi);
        void Txt(string s, double x, double y, double anchor) { var f = Ft(s); dc.DrawText(f, new Point(x - f.Width * anchor + (_t.Rtl ? f.Width : 0), y)); }

        var bottom = ActualHeight - AxisH;
        var max = (double)_r.Series.Max(p => p.Bytes.Total);
        if (max <= 0) max = 1024 * 1024;
        var step = NiceStep(max, _t.Decimal ? 1000 : 1024);
        var top = Math.Ceiling(max / step - 1e-9) * step;
        double Y(double v) => bottom - v / top * (bottom - Top);
        for (var v = 0.0; v <= top + step / 2; v += step)
        {
            var y = Math.Round(Y(v)) + .5;
            dc.DrawLine(v == 0 ? axis : grid, new(PlotLeft, y), new(PlotLeft + PlotW, y));
            Txt(v == 0 ? "0" : _t.Size((long)v), _t.Rtl ? PlotW + 8 : AxisW - 8, y - 8, _t.Rtl ? 0 : 1);
        }

        var n = _r.Series.Count;
        var width = Math.Max(1, Math.Min(24, Slot - Math.Max(2, Slot * .3)));
        if (_hover >= 0) dc.DrawRectangle(wash, null, new Rect(SlotX(_hover), Top, Slot, bottom - Top));
        for (var i = 0; i < n; i++)
        {
            var b = _r.Series[i].Bytes.Total;
            if (b <= 0) continue;
            double x = SlotX(i) + (Slot - width) / 2, y = Math.Min(Y(b), bottom - 1), rad = Math.Min(4, Math.Min(width / 2, bottom - y));
            var g = new StreamGeometry();
            using (var c = g.Open())
            {
                c.BeginFigure(new(x, bottom), true, true);
                c.LineTo(new(x, y + rad), false, false);
                c.ArcTo(new(x + rad, y), new Size(rad, rad), 0, false, SweepDirection.Clockwise, false, false);
                c.LineTo(new(x + width - rad, y), false, false);
                c.ArcTo(new(x + width, y + rad), new Size(rad, rad), 0, false, SweepDirection.Clockwise, false, false);
                c.LineTo(new(x + width, bottom), false, false);
            }
            g.Freeze();
            dc.DrawGeometry(bar, null, g);
        }
        string Short(int i)
        {
            var d = _r.Series[i].Start;
            if (_r.Step != Step.Day) return Label(d, _r.Step, _t, false);
            var oneMonth = _r.Series[0].Start.Month == _r.Series[^1].Start.Month;
            return d.ToString(n <= 7 ? "dddd" : oneMonth ? "%d" : "d MMM", _t.Culture);
        }
        var widest = Enumerable.Range(0, n).Max(i => Ft(Short(i)).Width) + 14;
        var every = Math.Max(1, (int)Math.Ceiling(widest / Slot));
        if (_r.Step == Step.Hour) every = new[] { 1, 2, 3, 4, 6, 12, 24 }.First(e => e >= Math.Min(every, 24));
        for (var i = 0; i < n; i += every)
        {
            var s = Short(i);
            var half = Ft(s).Width / 2;
            Txt(s, Math.Clamp(SlotX(i) + Slot / 2, half, ActualWidth - half), bottom + 6, .5);
        }
    }
}
