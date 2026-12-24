$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
$type = [Windows.Networking.Connectivity.NetworkInformation,Windows.Networking.Connectivity,ContentType=WindowsRuntime]
$value = @{}
if ($env:NEXA_NETWORK_ACTION -eq 'online') {
    $profile = $type::GetInternetConnectionProfile()
    $value.online = ($null -ne $profile -and $profile.GetNetworkConnectivityLevel().ToString() -eq 'InternetAccess')
} elseif ($env:NEXA_NETWORK_ACTION -eq 'wifi') {
    $profiles = @($type::GetConnectionProfiles() | Where-Object {
        $_.IsWlanConnectionProfile -and $_.GetNetworkConnectivityLevel().ToString() -ne 'None'
    })
    if ($profiles.Count -eq 1) {
        $ssid = [string]$profiles[0].WlanConnectionProfileDetails.GetConnectedSsid()
        if ($ssid.Length -le 120) { $value.ssid = $ssid }
    }
} else { exit 2 }
[Console]::WriteLine((ConvertTo-Json -InputObject $value -Compress))
