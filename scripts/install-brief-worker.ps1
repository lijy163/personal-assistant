$ErrorActionPreference='Stop'
$dir=Join-Path $env:LOCALAPPDATA 'PersonalAssistantBrief'
[void][IO.Directory]::CreateDirectory($dir)
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'brief-worker.cjs') -Destination $dir -Force
$node=(Get-Command node.exe).Source
$wrapper=@"
`$ErrorActionPreference='Stop'
`$settings=Get-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings'
if (`$settings.ProxyEnable -and `$settings.ProxyServer -match '^127\.0\.0\.1:\d+`$') {
    `$env:HTTPS_PROXY='http://'+`$settings.ProxyServer
    `$env:HTTP_PROXY=`$env:HTTPS_PROXY
}
& '__NODE__' (Join-Path `$PSScriptRoot 'brief-worker.cjs')
exit `$LASTEXITCODE
"@
$path=Join-Path $dir 'run.ps1'
Set-Content -LiteralPath $path -Value $wrapper.Replace('__NODE__',$node.Replace("'","''")) -Encoding UTF8
$action=New-ScheduledTaskAction -WorkingDirectory $dir -Execute "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -Argument ('-NoProfile -NonInteractive -WindowStyle Hidden -File "'+$path+'"')
$user=[Security.Principal.WindowsIdentity]::GetCurrent().Name
$triggers=@((New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(1) -RepetitionInterval (New-TimeSpan -Minutes 3)),(New-ScheduledTaskTrigger -AtLogOn -User $user))
$settings=New-ScheduledTaskSettingsSet -StartWhenAvailable -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -MultipleInstances IgnoreNew -ExecutionTimeLimit (New-TimeSpan -Minutes 14)
$principal=New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive -RunLevel Limited
Register-ScheduledTask -TaskName 'PersonalAssistant-Brief' -Action $action -Trigger $triggers -Settings $settings -Principal $principal -Force | Out-Null
Start-ScheduledTask -TaskName 'PersonalAssistant-Brief'
