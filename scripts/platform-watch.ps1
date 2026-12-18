param([switch]$CheckOnly)
$ErrorActionPreference='Stop'
$server=(Get-Content -Raw -LiteralPath "$HOME\.ssh\pa_weather.host").Trim()
if($server -notmatch '^[0-9a-zA-Z.-]+$'){throw 'Invalid host'}
$stateFile=Join-Path $PSScriptRoot 'watch-state.json'
$previous=@{failures=0;alert=$false}
if(Test-Path -LiteralPath $stateFile){$previous=Get-Content -Raw -LiteralPath $stateFile | ConvertFrom-Json}
$healthy=$false
try {
    $request=[Net.HttpWebRequest]::Create("http://$server/api/system/health")
    $request.Proxy=$null
    $request.AllowAutoRedirect=$false
    $request.Timeout=8000
    $request.ReadWriteTimeout=8000
    $response=$request.GetResponse()
    try {
        $reader=[IO.StreamReader]::new($response.GetResponseStream())
        $buffer=New-Object char[] 8192
        $n=$reader.ReadBlock($buffer,0,$buffer.Length)
        $result=([string]::new($buffer,0,$n) | ConvertFrom-Json)
        $healthy=$response.StatusCode -eq 200 -and $result.code -eq 'SUCCESS' -and $result.data.status -eq 'UP' -and $result.data.database -eq 'UP'
    } finally {$response.Close()}
} catch {$healthy=$false}
if($CheckOnly){if(!$healthy){throw 'Health unavailable'};Write-Output 'UP';exit 0}
$failures=if($healthy){0}else{1+[int]$previous.failures}
$alert=$failures -ge 3
$state=@{time=(Get-Date).ToString('o');healthy=$healthy;failures=$failures;alert=$alert}
if($alert -ne [bool]$previous.alert){
    $message=if($alert){'Three health checks failed. Check this PC network and the blog server.'}else{'Blog server health recovered.'}
    Add-Content -LiteralPath (Join-Path $PSScriptRoot 'events.log') -Value ($state.time+' '+$message)
    Add-Type -AssemblyName System.Windows.Forms
    Add-Type -AssemblyName System.Drawing
    $tray=New-Object System.Windows.Forms.NotifyIcon
    try {
        $tray.Icon=[Drawing.SystemIcons]::Information
        $tray.Visible=$true
        $tray.ShowBalloonTip(8000,'Personal Assistant',$message,[Windows.Forms.ToolTipIcon]::Info)
        Start-Sleep -Seconds 9
    } finally {$tray.Dispose()}
}
$state | ConvertTo-Json | Set-Content -LiteralPath $stateFile -Encoding UTF8
