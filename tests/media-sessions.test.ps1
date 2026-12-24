# Run the production decision block with synthetic sessions only.
$ErrorActionPreference='Stop'
$src=Get-Content "$PSScriptRoot/../jarvis-agent/src/main/resources/media-now-playing.ps1" -Raw
$from=$src.IndexOf('if ($env:NEXA_MEDIA_ACTION')
$to=$src.IndexOf('$session = $manager.GetCurrentSession()')
if($from -lt 0 -or $to -lt $from){throw 'Media action block missing'}
$block=$src.Substring($from,$to-$from).Replace('$env:NEXA_MEDIA_ACTION','$action').Replace('exit ','return ')
$block=$block.Replace('[Console]::WriteLine','Write-Output ')
$run=[scriptblock]::Create($block)
function Wait-Operation($operation,$type){return $operation}
$manager=[pscustomobject]@{items=@()}
$manager|Add-Member ScriptMethod GetSessions {return $this.items}
foreach($action in 'pause','resume'){
    foreach($state in 'Playing','Paused'){
        $player=[pscustomobject]@{PlaybackStatus=$state;calls=0}
        $player|Add-Member ScriptMethod GetPlaybackInfo {return $this}
        $player|Add-Member ScriptMethod TryPauseAsync {$this.calls++;$this.PlaybackStatus='Paused';return $true}
        $player|Add-Member ScriptMethod TryPlayAsync {$this.calls++;$this.PlaybackStatus='Playing';return $true}
        foreach($count in 0,2,1){
            $manager.items=@($player)*$count
            $output=@(& $run)
            if($count -ne 1){
                if($output[0] -ne 2 -or $player.calls){throw 'Nonunique player was controlled'}
                continue
            }
            $desired=if($action -eq 'pause'){'Paused'}else{'Playing'}
            if($output[1] -ne 0 -or !($output[0]|ConvertFrom-Json).verified -or $player.PlaybackStatus -ne $desired -or $player.calls -ne [int]($desired -ne $state)){throw 'Unsafe playback transition'}
        }
    }
}
Write-Output '12 media state cases passed'
