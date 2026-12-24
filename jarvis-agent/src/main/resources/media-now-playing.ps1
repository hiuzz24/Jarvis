$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
Add-Type -AssemblyName System.Runtime.WindowsRuntime
$managerType = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager,Windows.Media.Control,ContentType=WindowsRuntime]
$propertiesType = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties,Windows.Media.Control,ContentType=WindowsRuntime]
$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.IsGenericMethodDefinition -and $_.GetParameters().Count -eq 1 -and
    $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation' + [char]96 + '1'
} | Select-Object -First 1

function Wait-Operation($operation, [Type] $resultType) {
    $task = $asTask.MakeGenericMethod($resultType).Invoke($null, @($operation))
    if (!$task.Wait(2000)) { throw 'Media query timed out' }
    return $task.Result
}

function Limit-Label([string] $text) {
    if ($text.Length -le 120) { return $text }
    return $text.Substring(0, 120)
}


function Invoke-NexaMediaControl($manager, [string] $action) {
    if ($action -notin @('pause','resume','stop')) { throw 'Invalid media action' }
    # Stopped sessions retain metadata and may be resumed. Never choose between multiple candidates.
    $sessions = @($manager.GetSessions() | Where-Object {
        $_.GetPlaybackInfo().PlaybackStatus.ToString() -in @('Playing','Paused','Stopped','Opened')
    })
    if ($sessions.Count -ne 1) { throw 'Media target unavailable or ambiguous' }
    $target = $sessions[0]
    $before = $target.GetPlaybackInfo().PlaybackStatus.ToString()
    $desired = switch ($action) { 'pause' {'Paused'} 'resume' {'Playing'} 'stop' {'Stopped'} }
    $acceptable = if ($action -eq 'stop') { @('Stopped','Paused') } else { @($desired) }
    $sent = $false
    if ($before -notin $acceptable) {
        $operation = switch ($action) {
            'pause' { $target.TryPauseAsync() }
            'resume' { $target.TryPlayAsync() }
            'stop' { $target.TryStopAsync() }
        }
        $sent = $true
        # An API acceptance is not effect verification. Even false may accompany a changed state.
        $null = Wait-Operation $operation ([bool])
    }
    $timer = [Diagnostics.Stopwatch]::StartNew()
    do {
        $state = $target.GetPlaybackInfo().PlaybackStatus.ToString()
        if ($state -in $acceptable) { break }
        Start-Sleep -Milliseconds 50
    } while ($timer.ElapsedMilliseconds -lt 1200)
    return @{verified=($state -in $acceptable);sent=$sent;playbackStatus=$state}
}

function Read-NexaMedia($manager) {
    $result = @{ title=''; artist=''; playbackStatus='None' }
    $session = $manager.GetCurrentSession()
    if ($session) {
        $result.playbackStatus = $session.GetPlaybackInfo().PlaybackStatus.ToString()
        if ($result.playbackStatus -in @('Playing','Paused','Stopped','Opened')) {
            $properties = Wait-Operation ($session.TryGetMediaPropertiesAsync()) $propertiesType
            if ($properties) {
                $result.title = Limit-Label $properties.Title
                $result.artist = Limit-Label $properties.Artist
            }
        }
    }
    return $result
}

$manager = Wait-Operation ($managerType::RequestAsync()) $managerType
if ($env:NEXA_MEDIA_ACTION -in @('pause','resume','stop')) {
    $result = Invoke-NexaMediaControl $manager $env:NEXA_MEDIA_ACTION
} else {
    $result = Read-NexaMedia $manager
}
[Console]::WriteLine(($result | ConvertTo-Json -Compress))
