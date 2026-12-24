# Windows PowerShell 5.1. Synthetic RGB pixels only. No capture, network or input events.
$ErrorActionPreference='Stop'
Add-Type -AssemblyName System.Runtime.WindowsRuntime,System.Drawing
$null=[Windows.Graphics.Imaging.SoftwareBitmap,Windows.Foundation,ContentType=WindowsRuntime]
$null=[Windows.Media.Ocr.OcrEngine,Windows.Foundation,ContentType=WindowsRuntime]
$null=[Windows.Globalization.Language,Windows.Globalization,ContentType=WindowsRuntime]
$engine=[Windows.Media.Ocr.OcrEngine]::TryCreateFromLanguage([Windows.Globalization.Language]::new('en-US'))
if (!$engine) {throw 'Missing Windows en-US OCR'}
$asTask=[System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.IsGenericMethod -and $_.GetParameters().Count -eq 1 -and
    $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
} | Select-Object -First 1
$wait=$asTask.MakeGenericMethod([Windows.Media.Ocr.OcrResult])
function Read-SyntheticLabel([Drawing.Bitmap]$Image) {
    $bits=$Image.LockBits([Drawing.Rectangle]::new(0,0,840,420),'ReadOnly','Format32bppArgb')
    try {
        $bytes=New-Object byte[] (840*420*4)
        [Runtime.InteropServices.Marshal]::Copy($bits.Scan0,$bytes,0,$bytes.Length)
    } finally { $Image.UnlockBits($bits) }
    $buffer=[System.Runtime.InteropServices.WindowsRuntime.WindowsRuntimeBufferExtensions]::AsBuffer($bytes)
    $bitmap=[Windows.Graphics.Imaging.SoftwareBitmap]::CreateCopyFromBuffer($buffer,
        [Windows.Graphics.Imaging.BitmapPixelFormat]::Bgra8,840,420,[Windows.Graphics.Imaging.BitmapAlphaMode]::Ignore)
    try {
        $task=$wait.Invoke($null,@($engine.RecognizeAsync($bitmap)))
        if (!$task.Wait(8000)) { throw 'OCR timeout' }
        return $task.Result.Lines | ForEach-Object {$_.Words}
    } finally { $bitmap.Dispose() }
}
$labels=0
$cells=0
$inside=0
$font=[Drawing.Font]::new('Segoe UI',32,[Drawing.FontStyle]::Bold)
try {
    foreach($cell in 1..9) {
        $x=20+(($cell-1)%3)*280
        $y=20+[Math]::Floor(($cell-1)/3)*140
        $button=[Drawing.Rectangle]::new($x,$y,240,100)
        $image=[Drawing.Bitmap]::new(840,420)
        $graphics=[Drawing.Graphics]::FromImage($image)
        try {
            $graphics.Clear([Drawing.Color]::White)
            $graphics.FillRectangle([Drawing.Brushes]::DarkGreen,$button)
            $graphics.DrawString('PLAY',$font,[Drawing.Brushes]::White,$x+60,$y+20)
            $words=@(Read-SyntheticLabel $image)
            if ($words.Count -ne 1) {continue}
            if ($words[0].Text -ceq 'PLAY') {$labels++}
            $r=$words[0].BoundingRect
            $zone=1+[Math]::Floor(($r.X+$r.Width/2)/280)+3*[Math]::Floor(($r.Y+$r.Height/2)/140)
            if ($cell -eq $zone) {$cells++}
            if ($r.Width -gt 0 -and $r.Height -gt 0 -and $r.X -ge $x -and $r.Y -ge $y -and
                $r.X+$r.Width -le $button.Right -and $r.Y+$r.Height -le $button.Bottom) {$inside++}
        } finally { $graphics.Dispose();$image.Dispose() }
    }
} finally { $font.Dispose() }
Write-Output "Windows OCR en-US exact=$labels/9 cell=$cells/9 wordInsideButton=$inside/9"
if ($labels -ne 9 -or $cells -ne 9 -or $inside -ne 9) {throw 'OCR fixture mismatch'}
