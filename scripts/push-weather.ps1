param(
    [Parameter(Mandatory=$true)][ValidateNotNullOrEmpty()][string]$Content,
    [string]$Date = ([TimeZoneInfo]::ConvertTimeBySystemTimeZoneId([DateTime]::UtcNow,"China Standard Time").ToString("yyyy-MM-dd")),
    [string]$Server = $env:PA_WEATHER_HOST
)
$ErrorActionPreference = "Stop"
if (!$Server) { $Server = (Get-Content -Raw (Join-Path $HOME ".ssh/pa_weather.host")).Trim() }
if ($Server -notmatch "^[a-zA-Z0-9.-]+$") { throw "Invalid host" }
if ($Content.Trim().Length -eq 0 -or $Content.Length -gt 4000) { throw "Invalid report length" }
$payload = @{ date=$Date; content=$Content } | ConvertTo-Json -Compress
$OutputEncoding = [Text.UTF8Encoding]::new($false)
$key = Join-Path $HOME ".ssh/pa_weather"
$result = $payload | ssh.exe -T -i $key -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=yes -o ConnectTimeout=10 -o ServerAliveInterval=10 -o ServerAliveCountMax=3 "pa-weather@$Server"
if ($LASTEXITCODE -ne 0 -or $result -notin @("ACCEPTED","ALREADY_ACCEPTED")) {
    throw "Weather push not confirmed. Check the notification log before retrying."
}
$result
