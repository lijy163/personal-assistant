$ErrorActionPreference='Stop'
$server=(Get-Content -Raw -LiteralPath "$HOME\.ssh\pa_weather.host").Trim()
if($server -notmatch '^[a-zA-Z0-9.-]+$'){ throw 'Invalid SSH host' }
Write-Host 'After SSH connects, open http://127.0.0.1:18189/butler in this browser. Keep this terminal open. Ctrl+C closes the tunnel.'
ssh.exe -T -N -o BatchMode=yes -o IdentitiesOnly=yes -o StrictHostKeyChecking=yes -o ExitOnForwardFailure=yes -o ServerAliveInterval=30 -i "$HOME\.ssh\id_ed25519" -L 127.0.0.1:18189:127.0.0.1:8189 "root@$server"
exit $LASTEXITCODE
