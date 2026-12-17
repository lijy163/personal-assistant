param(
    [string]$Destination = 'D:\Backups\PersonalAssistant',
    [string]$Server = (Get-Content -Raw (Join-Path $HOME '.ssh\pa_weather.host')).Trim()
)
$ErrorActionPreference = 'Stop'
if ($Server -notmatch '^[a-zA-Z0-9.-]+$') { throw 'Invalid backup host' }
Add-Type -AssemblyName System.Security
$key = Join-Path $HOME '.ssh\pa_backup'
$lines = @(& "$env:SystemRoot\System32\OpenSSH\ssh.exe" -T -o BatchMode=yes -o StrictHostKeyChecking=yes -o IdentitiesOnly=yes -o ConnectTimeout=12 -o ServerAliveInterval=15 -o ServerAliveCountMax=3 -i $key "pa-backup@$Server")
if ($LASTEXITCODE -ne 0 -or $lines.Count -lt 2) { throw 'Backup transfer failed' }
if ($lines[0] -notmatch '^([0-9a-f]{64}) (pa-\d{8}-\d{6}\.cms)$') { throw 'Bad manifest' }
$expected = $Matches[1]
$name = $Matches[2]
$when = [datetime]::ParseExact($name.Substring(3,15),'yyyyMMdd-HHmmss',[cultureinfo]::InvariantCulture)
if ($when -lt (Get-Date).AddHours(-30)) { throw 'Backup is stale' }
$bytes = [Convert]::FromBase64String(($lines[1..($lines.Count-1)] -join ''))
$sha = [Security.Cryptography.SHA256]::Create()
try { $actual = [BitConverter]::ToString($sha.ComputeHash($bytes)).Replace('-','') } finally { $sha.Dispose() }
if ($expected -ne $actual) { throw 'Checksum mismatch' }
$cms = New-Object Security.Cryptography.Pkcs.EnvelopedCms
$cms.Decode($bytes)
$cms.Decrypt()
$plain = $cms.ContentInfo.Content
if ($plain[0] -ne 31 -or $plain[1] -ne 139) { throw 'Unexpected archive format' }
$stream = [IO.MemoryStream]::new($plain)
$gzip = [IO.Compression.GZipStream]::new($stream,[IO.Compression.CompressionMode]::Decompress)
try { $gzip.CopyTo([IO.Stream]::Null) } finally { $gzip.Dispose(); $stream.Dispose(); [Array]::Clear($plain,0,$plain.Length) }
[void][IO.Directory]::CreateDirectory($Destination)
function Get-BackupDigest([string]$Path) {
    $algo = [Security.Cryptography.SHA256]::Create()
    $source = [IO.File]::OpenRead($Path)
    try { return [BitConverter]::ToString($algo.ComputeHash($source)).Replace("-","") }
    finally { $source.Dispose(); $algo.Dispose() }
}
$file = Join-Path $Destination $name
if (!(Test-Path -LiteralPath $file) -or (Get-BackupDigest $file) -ne $expected) {
    [IO.File]::WriteAllBytes("$file.part",$bytes)
    Move-Item -LiteralPath "$file.part" -Destination $file -Force
}
if ((Get-BackupDigest $file) -ne $expected) { throw 'Stored backup damaged' }
Get-ChildItem -LiteralPath $Destination -File | Where-Object { $_.Name -match '^pa-\d{8}-\d{6}\.cms$' } |
    Sort-Object Name -Descending | Select-Object -Skip 30 | ForEach-Object { Remove-Item -LiteralPath $_.FullName }
[IO.File]::WriteAllText((Join-Path $Destination "last-verified.txt"),((Get-Date).ToString("s") + " " + $name + " " + $expected))
Write-Output "Verified $name ($($bytes.Length) bytes)"
