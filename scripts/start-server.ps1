param(
    [switch]$Cloud,
    [string]$QwenEnvFile
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')

$jar = Join-Path $JarvisRoot 'jarvis-server\target\jarvis-server-0.0.1.jar'
if (-not (Test-Path -LiteralPath $jar)) {
    throw 'Server JAR missing. Run mvnw.cmd clean verify from the project root.'
}

Import-JarvisDatabaseEnvironment
$previousKey = $env:QWEN_API_KEY
$previousEnabled = $env:QWEN_ENABLED
$previousProvider = $env:JARVIS_AI_PROVIDER
$previousGeminiKey=$env:GEMINI_API_KEY
$ttsEnvironment = @{}
foreach ($name in @('QWEN_TTS_API_KEY', 'QWEN_TTS_BASE_URL')) {
    $ttsEnvironment[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}
try {
    $protectedPath=Join-Path $JarvisRoot '.local\secrets\gemini-key.dpapi'
    if([string]::IsNullOrWhiteSpace($env:GEMINI_API_KEY) -and (Test-Path -LiteralPath $protectedPath)){
        $secret=([IO.File]::ReadAllText($protectedPath).Trim()) | ConvertTo-SecureString
        try{$env:GEMINI_API_KEY=[Net.NetworkCredential]::new('', $secret).Password.Trim()}finally{$secret.Dispose()}
    }
    if([string]::IsNullOrWhiteSpace($env:GEMINI_API_KEY)){$env:GEMINI_API_KEY=[Environment]::GetEnvironmentVariable('GEMINI_API_KEY','User')}
    if($env:GEMINI_API_KEY){$env:GEMINI_API_KEY=$env:GEMINI_API_KEY.Trim()}
    foreach ($name in @('QWEN_API_KEY', 'QWEN_TTS_API_KEY', 'QWEN_TTS_BASE_URL')) {
        if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($name, 'Process'))) {
            [Environment]::SetEnvironmentVariable($name, [Environment]::GetEnvironmentVariable($name, 'User'), 'Process')
        }
    }
    if ($QwenEnvFile) {
        $keys = @{}
        foreach ($line in [IO.File]::ReadLines((Resolve-Path -LiteralPath $QwenEnvFile).ProviderPath)) {
            if ($line -match '^\s*(?:export\s+)?(QWEN_API_KEY|DASHSCOPE_API_KEY)\s*=\s*(.*?)\s*$') {
                $name = $Matches[1]
                $value = $Matches[2]
                if ($keys.ContainsKey($name)) { throw 'Duplicate Qwen key entry in the environment file.' }
                if ($value -match '^([''"])(.*)\1$') { $value = $Matches[2] }
                $keys[$name] = $value
            }
        }
        if ($keys.ContainsKey('QWEN_API_KEY')) { $env:QWEN_API_KEY = $keys['QWEN_API_KEY'] }
        elseif ($keys.ContainsKey('DASHSCOPE_API_KEY')) { $env:QWEN_API_KEY = $keys['DASHSCOPE_API_KEY'] }
        else { throw 'No QWEN_API_KEY or DASHSCOPE_API_KEY entry found.' }
    } elseif ([string]::IsNullOrWhiteSpace($env:QWEN_API_KEY)) {
        $env:QWEN_API_KEY = $env:DASHSCOPE_API_KEY
    }
    if ($env:QWEN_API_KEY) { $env:QWEN_API_KEY = $env:QWEN_API_KEY.Trim() }
    if ($Cloud) {
        $key = ([string]$env:QWEN_API_KEY).Trim()
        if ($key -cnotmatch '^[!-~]{12,256}$') {
            if ($QwenEnvFile) {
                throw 'Qwen API key in the specified file is empty or malformed.'
            }
            Write-Host 'A Qwen API key is required. Enter your Alibaba Model Studio key below.'
            $secureKey = Read-Host 'Qwen API key' -AsSecureString
            try {
                $key = [Net.NetworkCredential]::new('', $secureKey).Password.Trim()
            } finally {
                $secureKey.Dispose()
            }
            if ($key -cnotmatch '^[!-~]{12,256}$') {
                throw 'Qwen API key is empty or malformed. Restart with a valid Alibaba Model Studio key.'
            }
        }
        $env:QWEN_API_KEY = $key
        $env:QWEN_ENABLED = 'true'
        $env:JARVIS_AI_PROVIDER = 'qwen'
    }
    & (Get-JarvisJava) -jar $jar "--server.port=$JarvisServerPort"
    $serverExitCode = $LASTEXITCODE
} finally {
    $env:QWEN_API_KEY = $previousKey
    $env:QWEN_ENABLED = $previousEnabled
    $env:JARVIS_AI_PROVIDER = $previousProvider
    $env:GEMINI_API_KEY=$previousGeminiKey
    foreach ($name in $ttsEnvironment.Keys) {
        [Environment]::SetEnvironmentVariable($name, $ttsEnvironment[$name], 'Process')
    }
}
exit $serverExitCode
