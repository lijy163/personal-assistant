# Run from an opted-in repository. Never read the diff, author, remote URL or message body.
param([switch]$Send)
$ErrorActionPreference = 'Stop'
function Read-CommitField([string]$Format) {
    $value = & git --no-pager log -1 --no-show-signature "--format=$Format" HEAD
    if ($LASTEXITCODE -ne 0 -or !$value) { throw 'No committed revision.' }
    return ([string]$value).Trim()
}
$root = & git rev-parse --show-toplevel
if ($LASTEXITCODE -ne 0) { throw 'Run from a Git working tree.' }
$project = Split-Path -Leaf $root
$hash = Read-CommitField '%H'
$title = Read-CommitField '%s'
if ($hash -notmatch '^[0-9a-f]{40,64}$' -or $project.Length -gt 120 -or $title.Length -gt 200) { throw 'Invalid revision or title length.' }
if ("$project $title" -match '(?i)(://|@|password|secret|token|api.key|pa_pat_|ghp_|sk-|密码|密钥|验证码|\d{11,})') { throw 'Potentially sensitive commit metadata. Skipped.' }
$stamp = [DateTimeOffset]::FromUnixTimeSeconds([long](Read-CommitField '%ct')).ToOffset([TimeSpan]::FromHours(8))
$sha = [Security.Cryptography.SHA256]::Create()
try { $key = [BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes("git|$project|$hash"))).Replace('-','').ToLowerInvariant() }
finally { $sha.Dispose() }
$payload = @{
    fingerprint=$key; title=$title; projectName=$project; commitHash=$hash; source='GIT'
    taskGoal=$title; coreChanges=$title; markdownContent="## $title" + [Environment]::NewLine + "Git $hash"
    occurredAt=$stamp.ToString('yyyy-MM-ddTHH:mm:ss')
} | ConvertTo-Json
if (!$Send) { $payload; return }
if ($env:PERSONAL_ASSISTANT_PAT -notlike 'pa_pat_*') { throw 'Missing devlog:write PAT.' }
$headers = @{Authorization="Bearer $env:PERSONAL_ASSISTANT_PAT"}
$response = Invoke-RestMethod -Uri 'http://127.0.0.1:18189/api/devlogs/ingest' -MaximumRedirection 0 -TimeoutSec 10 -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($payload))
if ($response.code -ne 'SUCCESS') { throw 'Development log rejected.' }
Write-Output "DevLog $($response.data)"
