# Draws the application icon (the Quack duck from tools\duck-*.svg on a little TV) into windows\QuackTV.App\Assets\quacktv.ico.
# Needs only Windows PowerShell or pwsh; run again after changing the drawing.
# -Preview <file.png> also saves the icon at several sizes on dark and light backgrounds.
param([string]$Preview)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

function Get-Color([string]$hex) { [Drawing.ColorTranslator]::FromHtml($hex) }
function New-Brush([string]$hex) { New-Object Drawing.SolidBrush (Get-Color $hex) }
function New-Pen([string]$hex, [float]$width) {
    $pen = New-Object Drawing.Pen (Get-Color $hex), $width
    $pen.StartCap = $pen.EndCap = 'Round'
    $pen.LineJoin = 'Round'
    $pen
}
function New-RoundedBox([float]$x, [float]$y, [float]$w, [float]$h, [float]$d) {
    $path = New-Object Drawing.Drawing2D.GraphicsPath
    $path.AddArc($x, $y, $d, $d, 180, 90)
    $path.AddArc($x + $w - $d, $y, $d, $d, 270, 90)
    $path.AddArc($x + $w - $d, $y + $h - $d, $d, $d, 0, 90)
    $path.AddArc($x, $y + $h - $d, $d, $d, 90, 90)
    $path.CloseFigure()
    $path
}

# Draws one of the duck SVGs. They use only <path> with absolute M, L, C and Z.
function Add-Duck($g, [string]$name, [float]$scale, [float]$x, [float]$y) {
    $g.TranslateTransform($x, $y)
    $g.ScaleTransform($scale, $scale)
    [xml]$svg = Get-Content -Raw (Join-Path $PSScriptRoot "..\..\tools\$name.svg")
    foreach ($shape in $svg.svg.path) {
        $path = New-Object Drawing.Drawing2D.GraphicsPath 'Winding'
        foreach ($part in [regex]::Matches($shape.d, '([MLCZ])([^MLCZ]*)')) {
            $n = [float[]]@([regex]::Matches($part.Groups[2].Value, '-?[\d.]+') | ForEach-Object { [float]::Parse($_.Value, [cultureinfo]::InvariantCulture) })
            if ($part.Groups[1].Value -eq 'Z') { $path.CloseFigure(); continue }
            if ($part.Groups[1].Value -eq 'M') { $path.StartFigure(); $px, $py = $n[0], $n[1]; continue }
            $step = if ($part.Groups[1].Value -eq 'C') { 6 } else { 2 }
            for ($i = 0; $i -lt $n.Count; $i += $step) {
                if ($step -eq 6) { $path.AddBezier($px, $py, $n[$i], $n[$i + 1], $n[$i + 2], $n[$i + 3], $n[$i + 4], $n[$i + 5]) }
                else { $path.AddLine($px, $py, $n[$i], $n[$i + 1]) }
                $px, $py = $n[$i + $step - 2], $n[$i + $step - 1]
            }
        }
        if ($shape.fill -ne 'none') { $g.FillPath((New-Brush $shape.fill), $path) }
        if ($shape.stroke) { $g.DrawPath((New-Pen $shape.stroke ([float]::Parse($shape.'stroke-width', [cultureinfo]::InvariantCulture))), $path) }
        $path.Dispose()
    }
}

function New-IconBitmap([int]$size) {
    $bitmap = New-Object Drawing.Bitmap $size, $size
    $g = [Drawing.Graphics]::FromImage($bitmap)
    $g.SmoothingMode = 'AntiAlias'
    $g.PixelOffsetMode = 'HighQuality'
    $g.ScaleTransform($size / 256, $size / 256)   # drawn once on a 256 grid

    # Small sizes drop the aerials and use the whole square, so the duck stays readable.
    $small = $size -le 32
    if ($small) {
        $frame = New-RoundedBox 0 0 256 256 72
        $screen = New-RoundedBox 18 18 220 220 48
    }
    else {
        $aerial = New-Pen '#2563C9' 14
        $g.DrawLine($aerial, 78, 14, 128, 58)
        $g.DrawLine($aerial, 178, 14, 128, 58)
        $g.FillEllipse((New-Brush '#2563C9'), 66, 2, 24, 24)
        $g.FillEllipse((New-Brush '#2563C9'), 166, 2, 24, 24)
        $frame = New-RoundedBox 4 46 248 208 68
        $screen = New-RoundedBox 22 64 212 172 44
    }
    $g.FillPath((New-Brush '#2563C9'), $frame)
    $g.FillPath((New-Brush '#8FD3FF'), $screen)

    # The duck looks out of the screen, cut off by its lower edge. Up to 48 px it is the simpler head.
    $g.SetClip($screen)
    if ($small) { Add-Duck $g 'duck-small' 3.3 22 24 }
    elseif ($size -le 48) { Add-Duck $g 'duck-small' 2.9 35 59 }
    else { Add-Duck $g 'duck-bust' 0.215 18 52 }

    $g.Dispose()
    $bitmap
}

$sizes = 16, 20, 24, 32, 40, 48, 64, 128, 256
$images = foreach ($size in $sizes) {
    $bitmap = New-IconBitmap $size
    $stream = New-Object IO.MemoryStream
    $bitmap.Save($stream, [Drawing.Imaging.ImageFormat]::Png)
    $bitmap.Dispose()
    , $stream.ToArray()
}

$out = Join-Path $PSScriptRoot '..\QuackTV.App\Assets\quacktv.ico'
New-Item -ItemType Directory -Force (Split-Path $out) | Out-Null
$ico = New-Object IO.MemoryStream
$writer = New-Object IO.BinaryWriter $ico
$writer.Write([uint16]0); $writer.Write([uint16]1); $writer.Write([uint16]$sizes.Count)
$offset = 6 + 16 * $sizes.Count
for ($i = 0; $i -lt $sizes.Count; $i++) {
    $side = [byte]($sizes[$i] % 256)   # 0 means 256
    $writer.Write($side); $writer.Write($side); $writer.Write([byte]0); $writer.Write([byte]0)
    $writer.Write([uint16]1); $writer.Write([uint16]32)
    $writer.Write([uint32]$images[$i].Length); $writer.Write([uint32]$offset)
    $offset += $images[$i].Length
}
foreach ($image in $images) { $writer.Write([byte[]]$image) }
[IO.File]::WriteAllBytes($out, $ico.ToArray())
Write-Host "wrote $out"

if ($Preview) {
    $sheet = New-Object Drawing.Bitmap 520, 560
    $g = [Drawing.Graphics]::FromImage($sheet)
    $g.Clear((Get-Color '#202020'))
    $g.FillRectangle((New-Brush '#F3F3F3'), 0, 420, 520, 140)
    $big = New-IconBitmap 256; $g.DrawImageUnscaled($big, 20, 20); $big.Dispose()
    $mid = New-IconBitmap 128; $g.DrawImageUnscaled($mid, 340, 84); $mid.Dispose()
    foreach ($row in 320, 460) {
        $x = 30
        foreach ($size in 64, 48, 32, 24, 20, 16) {
            $b = New-IconBitmap $size; $g.DrawImageUnscaled($b, $x, $row); $b.Dispose()
            $x += $size + 28
        }
    }
    $g.Dispose()
    $sheet.Save($Preview, [Drawing.Imaging.ImageFormat]::Png)
    $sheet.Dispose()
}
