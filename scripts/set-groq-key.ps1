
param([Security.SecureString]$Key)
$ErrorActionPreference='Stop'
Import-Module (Join-Path $PSHOME 'Modules\Microsoft.PowerShell.Security\Microsoft.PowerShell.Security.psd1') -ErrorAction Stop
$root=Split-Path -Parent $PSScriptRoot
$directory=Join-Path $root '.local\secrets'
if(!$Key){$Key=Read-Host 'Groq API key (not displayed)' -AsSecureString}
try{
 $plain=[Net.NetworkCredential]::new('', $Key).Password.Trim()
 if($plain -cnotmatch '^[!-~]{12,256}$'){throw 'Groq key is empty or malformed'}
 $protected=ConvertTo-SecureString $plain -AsPlainText -Force
 try{
  $null=New-Item -ItemType Directory $directory -Force
  ConvertFrom-SecureString $protected | Set-Content -LiteralPath (Join-Path $directory 'groq-key.dpapi') -Encoding ASCII -NoNewline
 }finally{$protected.Dispose()}
 Write-Host 'Groq credential saved with Windows DPAPI for the current Windows user. No provider was enabled.'
}finally{
 $plain=$null
 if($Key){$Key.Dispose()}
}
