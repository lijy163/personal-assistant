param(
    [Parameter(Mandatory=$true)][string]$Archive,
    [Parameter(Mandatory=$true)][string]$OutputFile
)
$ErrorActionPreference='Stop'
Add-Type -AssemblyName System.Security
$resolved=(Resolve-Path -LiteralPath $Archive).Path
$cms=New-Object Security.Cryptography.Pkcs.EnvelopedCms
$cms.Decode([IO.File]::ReadAllBytes($resolved))
$cms.Decrypt()
$bytes=$cms.ContentInfo.Content
if ($bytes[0] -ne 31 -or $bytes[1] -ne 139) { throw 'Invalid gzip header' }
$stream=[IO.File]::Open($ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputFile),[IO.FileMode]::CreateNew,[IO.FileAccess]::Write)
try { $stream.Write($bytes,0,$bytes.Length) } finally { $stream.Dispose(); [Array]::Clear($bytes,0,$bytes.Length) }
Write-Output 'Decrypted archive includes private configuration. Keep it protected.'
