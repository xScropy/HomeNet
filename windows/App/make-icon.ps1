Add-Type -AssemblyName System.Drawing
$sizes=16,20,24,32,48,64,256; $pngs=@()
foreach($s in $sizes){
  $b=New-Object Drawing.Bitmap $s,$s; $g=[Drawing.Graphics]::FromImage($b); $g.SmoothingMode='AntiAlias'; $g.PixelOffsetMode='HighQuality'
  $r=[single]($s*.24)*2; $p=New-Object Drawing.Drawing2D.GraphicsPath
  $p.AddArc(0,0,$r,$r,180,90);$p.AddArc($s-$r,0,$r,$r,270,90);$p.AddArc($s-$r,$s-$r,$r,$r,0,90);$p.AddArc(0,$s-$r,$r,$r,90,90);$p.CloseFigure()
  $g.FillPath((New-Object Drawing.SolidBrush ([Drawing.ColorTranslator]::FromHtml('#257de0'))),$p)
  $i=0; foreach($h in .28,.56,.42){ $w=$s*.15; $x=$s*(.22+.205*$i); $g.FillRectangle([Drawing.Brushes]::White,[single]$x,[single]($s*.78-$s*$h),[single]$w,[single]($s*$h)); $i++ }
  $m=New-Object IO.MemoryStream; $b.Save($m,[Drawing.Imaging.ImageFormat]::Png); $pngs+=,$m.ToArray()
}
$f=[IO.File]::Create((Join-Path $PSScriptRoot 'app.ico')); $w=New-Object IO.BinaryWriter $f
$w.Write([uint16]0);$w.Write([uint16]1);$w.Write([uint16]$sizes.Count); $o=6+16*$sizes.Count
for($i=0;$i -lt $sizes.Count;$i++){ $d=[byte]($sizes[$i]%256); $w.Write($d);$w.Write($d);$w.Write([uint16]0);$w.Write([uint16]1);$w.Write([uint16]32);$w.Write([uint32]$pngs[$i].Length);$w.Write([uint32]$o);$o+=$pngs[$i].Length }
foreach($x in $pngs){$w.Write($x)}; $w.Close()
