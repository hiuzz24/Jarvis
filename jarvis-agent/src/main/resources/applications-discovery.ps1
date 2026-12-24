$ErrorActionPreference='Stop'
[Console]::OutputEncoding=[Text.UTF8Encoding]::new($false)
$ProgressPreference='SilentlyContinue'
Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
using System.Text;
public static class JarvisApplicationManifest {
 [DllImport("kernel32.dll", CharSet=CharSet.Unicode, ExactSpelling=true)]
 private static extern IntPtr LoadLibraryExW(string path, IntPtr file, uint flags);
 [DllImport("kernel32.dll", ExactSpelling=true)]
 private static extern bool FreeLibrary(IntPtr module);
 [DllImport("kernel32.dll", ExactSpelling=true)]
 private static extern IntPtr FindResourceW(IntPtr module, IntPtr name, IntPtr type);
 [DllImport("kernel32.dll", ExactSpelling=true)]
 private static extern IntPtr LoadResource(IntPtr module, IntPtr resource);
 [DllImport("kernel32.dll", ExactSpelling=true)]
 private static extern IntPtr LockResource(IntPtr resource);
 [DllImport("kernel32.dll", ExactSpelling=true)]
 private static extern uint SizeofResource(IntPtr module, IntPtr resource);
 public static string Read(string path) {
  IntPtr module=LoadLibraryExW(path,IntPtr.Zero,0x22);
  if(module==IntPtr.Zero) return "highestAvailable";
  try {
   IntPtr resource=FindResourceW(module,new IntPtr(1),new IntPtr(24));
   if(resource==IntPtr.Zero) return "";
   uint length=SizeofResource(module,resource);
   if(length>131072) return "highestAvailable";
   IntPtr data=LockResource(LoadResource(module,resource));
   if(data==IntPtr.Zero) return "highestAvailable";
   byte[] bytes=new byte[length];
   Marshal.Copy(data,bytes,0,bytes.Length);
   return Encoding.UTF8.GetString(bytes);
  } finally { FreeLibrary(module); }
 }
}
'@
$items=[Collections.Generic.List[object]]::new()
function Add-App($Name,$Target,$Source,$Arguments='',$Mechanism='EXE'){
 if(!$Name -or !$Target -or $items.Count -ge 700){return}
 $items.Add([pscustomobject]@{name=[string]$Name;target=[string]$Target;source=$Source;arguments=[string]$Arguments;mechanism=$Mechanism})
}
$browserNames = 'msedge.exe','brave.exe','chrome.exe','firefox.exe'
$browserOnly = $env:JARVIS_DISCOVERY_BROWSERS -eq '1'
$clock=[Diagnostics.Stopwatch]::StartNew()
if(!$browserOnly -and !$env:JARVIS_DISCOVERY_PORTABLE){
$wsh=New-Object -ComObject WScript.Shell
foreach($root in @([Environment]::GetFolderPath('StartMenu'),[Environment]::GetFolderPath('CommonStartMenu'))){
 if(!$root){continue}
 Get-ChildItem -LiteralPath $root -Filter *.lnk -File -Recurse -ErrorAction SilentlyContinue |
 Select-Object -First 350 | ForEach-Object {
  try{$s=$wsh.CreateShortcut($_.FullName); Add-App $_.BaseName $s.TargetPath 'START_MENU' $s.Arguments}catch{}
 }
}
}
[Console]::Error.WriteLine("JARVIS discovery start_menu ms=$($clock.ElapsedMilliseconds) count=$($items.Count)")
$clock.Restart()
$before=$items.Count
if(!$env:JARVIS_DISCOVERY_PORTABLE){
foreach($root in @('HKCU:\Software\Microsoft\Windows\CurrentVersion\App Paths','HKLM:\Software\Microsoft\Windows\CurrentVersion\App Paths','HKLM:\Software\WOW6432Node\Microsoft\Windows\CurrentVersion\App Paths')){
 Get-ChildItem -LiteralPath $root -ErrorAction SilentlyContinue | ForEach-Object {
  if($browserOnly -and $_.PSChildName -notin $browserNames){return}
  $target=$_.GetValue('')
  if($target){Add-App $_.PSChildName.Replace('.exe','') ([string]$target).Trim('"') 'APP_PATHS'}
 }
}
foreach($root in @('HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall','HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall','HKLM:\Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall')){
 Get-ChildItem -LiteralPath $root -ErrorAction SilentlyContinue | Select-Object -First 350 | ForEach-Object {
  try {
   $icon=[string]$_.GetValue('DisplayIcon')
   $name=[string]$_.GetValue('DisplayName')
   if($icon -and $name -and $icon -match '^"?(.+?\.exe)"?(?:,\s*-?\d+)?$'){
    $target=$Matches[1]
    if(!$browserOnly -or [IO.Path]::GetFileName($target) -in $browserNames){
     Add-App $name $target 'INSTALLED_REGISTRATION'
    }
   }
  } catch {}
 }
}
}
[Console]::Error.WriteLine("JARVIS discovery registry ms=$($clock.ElapsedMilliseconds) count=$($items.Count-$before)")
$clock.Restart()
$before=$items.Count
if(!$browserOnly -and !$env:JARVIS_DISCOVERY_PORTABLE){
$registered=@{}
$packageIdPattern='^[A-Za-z0-9._-]+![A-Za-z0-9._-]+$'
try {
 Get-StartApps -ErrorAction Stop | Where-Object AppID -Match $packageIdPattern | ForEach-Object {
  if($_.Name){
   Add-App $_.Name $_.AppID 'PACKAGED_REGISTRATION' '' 'AUMID'
   $registered[$_.AppID]=$true
  }
 }
} catch { [Console]::Error.WriteLine('JARVIS Start catalog unavailable') }
# Read the Windows applications folder without opening Start or moving focus.
# Never resolve arbitrary files, protocol handlers, command lines or shortcuts here.
try {
 $folder=(New-Object -ComObject Shell.Application).NameSpace('shell:AppsFolder')
 foreach($entry in $folder.Items()){
  $appId=[string]$entry.Path
  if($appId -match $packageIdPattern -and !$registered.ContainsKey($appId) -and $entry.Name){
   Add-App $entry.Name $appId 'PACKAGED_REGISTRATION' '' 'AUMID'
   $registered[$appId]=$true
  }
 }
} catch { [Console]::Error.WriteLine('JARVIS AppsFolder unavailable') }
}
if($env:JARVIS_DISCOVERY_PORTABLE){
 $file=[IO.Path]::GetFullPath($env:JARVIS_DISCOVERY_PORTABLE)
 Add-App ([IO.Path]::GetFileNameWithoutExtension($file)) $file 'OWNER_PORTABLE'
}
[Console]::Error.WriteLine("JARVIS discovery aumid ms=$($clock.ElapsedMilliseconds) count=$($items.Count-$before)")
$clock.Restart()
$signatureMs=0L
$existsMs=0L
$normalized=0
$verified=@{}
$result=@(foreach($app in $items){
 $publisher=''
 $signed=$false
 $original=''
 $elevation=$false
 $stage=[Diagnostics.Stopwatch]::StartNew()
 $exists=$app.mechanism -eq 'EXE' -and [IO.File]::Exists($app.target)
 $existsMs+=$stage.ElapsedMilliseconds
 if($exists){
  try{
   $key=[IO.Path]::GetFullPath($app.target)
   $normalized++
   if(!$verified.ContainsKey($key)){
    $stage.Restart()
    try { $signature=Get-AuthenticodeSignature -LiteralPath $app.target }
    finally { $signatureMs+=$stage.ElapsedMilliseconds }
    $signed=$signature.Status -eq 'Valid'
    if($signed){$publisher=$signature.SignerCertificate.GetNameInfo([Security.Cryptography.X509Certificates.X509NameType]::SimpleName,$false)}
    $original=[Diagnostics.FileVersionInfo]::GetVersionInfo($app.target).OriginalFilename
    $elevation=[JarvisApplicationManifest]::Read($app.target) -match 'requireAdministrator|highestAvailable'
    $verified[$key]=@{signed=$signed;publisher=$publisher;original=$original;elevation=$elevation}
   }else{
    $signed=$verified[$key].signed
    $publisher=$verified[$key].publisher
    $original=$verified[$key].original
    $elevation=$verified[$key].elevation
   }
  }catch{}
 }
 [pscustomobject]@{name=$app.name;target=$app.target;source=$app.source;arguments=$app.arguments;mechanism=$app.mechanism;publisher=$publisher;signed=$signed;original=$original;elevation=$elevation}
})
[Console]::Error.WriteLine("JARVIS discovery validation ms=$($clock.ElapsedMilliseconds) existence_ms=$existsMs normalized=$normalized signatures_ms=$signatureMs signatures=$($verified.Count)")
ConvertTo-Json -InputObject $result -Depth 3 -Compress
