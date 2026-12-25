# Removes Niko Kadi for Windows: the program, its shortcuts and its Installed apps entry.
# Your saved games, scores and settings stay in %LOCALAPPDATA%\NikoKadi; delete that folder too to remove them.
$target = $PSScriptRoot
Get-Process 'Niko Kadi' -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$target*" } | Stop-Process -Force
foreach ($dir in @([Environment]::GetFolderPath('Programs'), [Environment]::GetFolderPath('Desktop'))) {
    Remove-Item (Join-Path $dir 'Niko Kadi.lnk') -ErrorAction SilentlyContinue
}
Remove-Item 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\NikoKadi' -Recurse -ErrorAction SilentlyContinue
Set-Location $env:TEMP
Remove-Item -Recurse -Force $target
