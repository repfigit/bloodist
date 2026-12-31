$ErrorActionPreference = "Stop"

$ServerUrl = if ($env:TODO_SERVER_URL) { $env:TODO_SERVER_URL.TrimEnd("/") } else { "http://127.0.0.1:8095" }
$InstallDir = Join-Path $env:LOCALAPPDATA "Programs\Todo"
$ExePath = Join-Path $InstallDir "Todo.exe"
$ConfigDir = Join-Path $env:APPDATA "TodoApp"
$ConfigPath = Join-Path $ConfigDir "config.json"

New-Item -ItemType Directory -Force -Path $InstallDir | Out-Null
New-Item -ItemType Directory -Force -Path $ConfigDir | Out-Null

# Close running instance if any
Get-Process -Name "Todo" -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
Start-Sleep -Milliseconds 300

Write-Host "Downloading Todo.exe from $ServerUrl..."
$TmpExe = "$ExePath.tmp"
Invoke-WebRequest -Uri "$ServerUrl/download/windows/Todo.exe" -OutFile $TmpExe -UseBasicParsing
Move-Item -Force $TmpExe $ExePath

if (-not (Test-Path $ConfigPath)) {
    @{ server_url = $ServerUrl; api_key = "" } | ConvertTo-Json | Set-Content -Encoding UTF8 $ConfigPath
}

# Create Start Menu shortcut
$StartMenu = Join-Path $env:APPDATA "Microsoft\Windows\Start Menu\Programs"
$ShortcutPath = Join-Path $StartMenu "Bloodist.lnk"
$WshShell = New-Object -ComObject WScript.Shell
$Shortcut = $WshShell.CreateShortcut($ShortcutPath)
$Shortcut.TargetPath = $ExePath
$Shortcut.WorkingDirectory = $InstallDir
$Shortcut.Description = "Bloodist — Data-sovereign self-hosted Todoist replacement"
$Shortcut.Save()

Write-Host ""
Write-Host "Installed Bloodist for Windows:"
Write-Host "  Executable: $ExePath"
Write-Host "  Shortcut:   $ShortcutPath"
Write-Host "  Launch:     Start Menu -> Bloodist (or run '$ExePath')"
Write-Host "  Update:     Use the in-app Update banner or re-run this command."
