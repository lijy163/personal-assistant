$ErrorActionPreference='Stop'
$dir='D:\PersonalAssistantOps\Watch'
[void][IO.Directory]::CreateDirectory($dir)
$path=Join-Path $dir 'platform-watch.ps1'
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'platform-watch.ps1') -Destination $path -Force
$user=[Security.Principal.WindowsIdentity]::GetCurrent().Name
$action=New-ScheduledTaskAction -WorkingDirectory $dir -Execute "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -Argument ('-NoProfile -NonInteractive -WindowStyle Hidden -File "'+$path+'"')
$trigger=New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(5) -RepetitionInterval (New-TimeSpan -Minutes 5)
$options=New-ScheduledTaskSettingsSet -StartWhenAvailable -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -MultipleInstances IgnoreNew -ExecutionTimeLimit (New-TimeSpan -Minutes 2)
$principal=New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive -RunLevel Limited
Register-ScheduledTask -TaskName 'PersonalAssistant-Health' -Action $action -Trigger $trigger -Settings $options -Principal $principal -Force | Out-Null
Start-ScheduledTask -TaskName 'PersonalAssistant-Health'
