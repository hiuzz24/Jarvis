# Run interactively in the Windows profile that runs NEXA. Never print the key.
param([Parameter(Mandatory)][ValidateSet('brave','chrome','edge')][string]$Browser)
$ErrorActionPreference='Stop'
Add-Type -AssemblyName System.Security
Add-Type -AssemblyName System.Windows.Forms
$dir=Join-Path $env:LOCALAPPDATA 'NEXA\personal-tabs'
[void][IO.Directory]::CreateDirectory($dir)
$file=Join-Path $dir ($Browser.ToLowerInvariant()+'.dpapi')
if (!(Test-Path -LiteralPath $file)) {
    $bytes=New-Object byte[] 32
    $random=[Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $random.GetBytes($bytes)
        $sealed=[Security.Cryptography.ProtectedData]::Protect($bytes,$null,'CurrentUser')
        $stream=[IO.File]::Open($file,'CreateNew','Write','None')
        try { $stream.Write($sealed,0,$sealed.Length) } finally { $stream.Dispose() }
    } finally { $random.Dispose(); [Array]::Clear($bytes,0,$bytes.Length) }
}
$bytes=[Security.Cryptography.ProtectedData]::Unprotect([IO.File]::ReadAllBytes($file),$null,'CurrentUser')
$form=New-Object Windows.Forms.Form
$form.Text="NEXA - $Browser"
$form.Width=490
$form.Height=145
$label=New-Object Windows.Forms.Label
$label.Text='Ma rieng tu. Chi nhap trong tien ich NEXA. Khong gui cho nguoi khac.'
$label.SetBounds(12,12,450,25)
$field=New-Object Windows.Forms.TextBox
$field.SetBounds(12,45,440,30)
$field.ReadOnly=$true
$field.Text=[Convert]::ToBase64String($bytes)
$form.Controls.AddRange(@($label,$field))
try { [void]$form.ShowDialog() } finally { $field.Clear();$form.Dispose();[Array]::Clear($bytes,0,$bytes.Length) }
