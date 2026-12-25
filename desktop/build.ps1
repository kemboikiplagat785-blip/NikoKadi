# Builds Niko Kadi for Windows and, with -Install, installs it for this user.
#   .\build.ps1            -> desktop\build\Niko Kadi\  (a self-contained app folder)
#   .\build.ps1 -Install   -> also copies it to %LOCALAPPDATA%\Programs\Niko Kadi,
#                             adds Start menu and desktop shortcuts, and lists it in Installed apps
# Needs JDK 17+ (javac, jar, jpackage) on PATH.
param([switch]$Install)
$ErrorActionPreference = 'Stop'

$here    = $PSScriptRoot
$main    = Join-Path $here '..\app\src\main' | Resolve-Path
$out     = Join-Path $here 'build'
$version = (Select-String -Path (Join-Path $here '..\app\build.gradle.kts') -Pattern 'versionName\s*=\s*"([^"]+)"').Matches[0].Groups[1].Value

Remove-Item -Recurse -Force $out -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force "$out\classes", "$out\input" | Out-Null

# the phone app's own server and Wi-Fi beacon, compiled against small desktop stand-ins
$sources = @(Get-ChildItem -Recurse "$here\src" -Filter *.java | ForEach-Object FullName) +
           "$main\java\com\kadi\nikokadi\KadiServer.java" +
           "$main\java\com\kadi\nikokadi\LanBeacon.java"
& javac --release 17 -encoding UTF-8 -d "$out\classes" @sources
if ($LASTEXITCODE) { throw 'javac failed' }
& jar --create --file "$out\input\nikokadi.jar" --main-class com.kadi.nikokadi.DesktopMain -C "$out\classes" .
if ($LASTEXITCODE) { throw 'jar failed' }
Copy-Item -Recurse "$main\assets" "$out\input\assets"

& jpackage --type app-image --name 'Niko Kadi' --dest $out `
    --input "$out\input" --main-jar nikokadi.jar `
    --icon "$here\nikokadi.ico" --app-version $version `
    --vendor 'Niko Kadi' --description 'Niko Kadi card game' `
    --add-modules java.base `
    --jlink-options '--strip-debug --no-man-pages --no-header-files --compress=zip-6'
if ($LASTEXITCODE) { throw 'jpackage failed' }
$app = Join-Path $out 'Niko Kadi'
Write-Host "Built $app (version $version)"

if (-not $Install) { return }

$target = Join-Path $env:LOCALAPPDATA 'Programs\Niko Kadi'
Get-Process 'Niko Kadi' -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$target*" } | Stop-Process -Force
Remove-Item -Recurse -Force $target -ErrorAction SilentlyContinue
Copy-Item -Recurse $app $target
Copy-Item "$here\uninstall.ps1" $target

$exe = Join-Path $target 'Niko Kadi.exe'
$shell = New-Object -ComObject WScript.Shell
foreach ($dir in @([Environment]::GetFolderPath('Programs'), [Environment]::GetFolderPath('Desktop'))) {
    $lnk = $shell.CreateShortcut((Join-Path $dir 'Niko Kadi.lnk'))
    $lnk.TargetPath = $exe
    $lnk.WorkingDirectory = $target
    $lnk.IconLocation = "$exe,0"
    $lnk.Description = 'Niko Kadi card game'
    $lnk.Save()
}

# listed in Settings > Apps > Installed apps, for this user only
$key = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\NikoKadi'
New-Item -Force $key | Out-Null
$size = [int]((Get-ChildItem -Recurse $target | Measure-Object Length -Sum).Sum / 1KB)
@{
    DisplayName     = 'Niko Kadi'
    DisplayVersion  = $version
    Publisher       = 'Niko Kadi'
    DisplayIcon     = "$exe,0"
    InstallLocation = $target
    UninstallString = "powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$target\uninstall.ps1`""
}.GetEnumerator() | ForEach-Object { Set-ItemProperty $key $_.Key $_.Value }
Set-ItemProperty $key EstimatedSize $size -Type DWord
Set-ItemProperty $key NoModify 1 -Type DWord
Set-ItemProperty $key NoRepair 1 -Type DWord
Write-Host "Installed to $target"
