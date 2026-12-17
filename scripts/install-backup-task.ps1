$ErrorActionPreference = 'Stop'
$root = "D:\Backups\PersonalAssistant\Task"
[void][IO.Directory]::CreateDirectory($root)
$script = Join-Path $root 'pull-backup.ps1'
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'pull-backup.ps1') -Destination $script -Force
$action = New-ScheduledTaskAction -WorkingDirectory $root -Execute "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -Argument ('-NoProfile -NonInteractive -WindowStyle Hidden -File "' + $script + '"')
$user = [Security.Principal.WindowsIdentity]::GetCurrent().Name
$triggers = @((New-ScheduledTaskTrigger -Daily -At '08:15'),(New-ScheduledTaskTrigger -AtLogOn -User $user))
$settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 15) -ExecutionTimeLimit (New-TimeSpan -Minutes 20) -MultipleInstances IgnoreNew
$principal = New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive -RunLevel Limited
Register-ScheduledTask -TaskName 'PersonalAssistant-EncryptedBackup' -Action $action -Trigger $triggers -Settings $settings -Principal $principal -Force | Out-Null
Start-ScheduledTask -TaskName 'PersonalAssistant-EncryptedBackup'
