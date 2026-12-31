$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$srcDir = Join-Path $root "src"
$outDir = Join-Path $env:LOCALAPPDATA "OpenLessDock"
$exe = Join-Path $outDir "OpenLessDock.exe"

New-Item -ItemType Directory -Force -Path $outDir | Out-Null

$csc = Join-Path $env:WINDIR "Microsoft.NET\Framework64\v4.0.30319\csc.exe"
if (-not (Test-Path $csc)) {
    $csc = Join-Path $env:WINDIR "Microsoft.NET\Framework\v4.0.30319\csc.exe"
}
if (-not (Test-Path $csc)) {
    throw "csc.exe not found; cannot compile OpenLessDock."
}

$fw = Split-Path $csc
$wpf = Join-Path $fw "WPF"
$sources = Get-ChildItem -Path $srcDir -Filter "*.cs" | Sort-Object Name | ForEach-Object { $_.FullName }
if (-not $sources -or $sources.Count -eq 0) {
    throw "No C# source files found under $srcDir."
}

# Stop previous OpenLessDock or legacy OpenLessTouch / VoiceFloat before replacing binary
foreach ($procName in @("OpenLessDock", "OpenLessTouch", "VoiceFloat")) {
    Get-Process -Name $procName -ErrorAction SilentlyContinue | Stop-Process -Force
}
Start-Sleep -Milliseconds 350

$iconPath = Join-Path $root "assets\openless-dock.ico"
$cscArgs = @(
    "/nologo",
    "/target:winexe",
    "/optimize+",
    "/utf8output",
    "/out:$exe",
    "/r:System.dll",
    "/r:System.Core.dll",
    "/r:System.Drawing.dll",
    "/r:System.Windows.Forms.dll",
    "/r:System.Web.Extensions.dll",
    "/r:$wpf\UIAutomationClient.dll",
    "/r:$wpf\UIAutomationTypes.dll",
    "/r:$wpf\WindowsBase.dll"
)
if (Test-Path $iconPath) {
    $cscArgs += "/win32icon:$iconPath"
}
$cscArgs += $sources

& $csc @cscArgs

if ($LASTEXITCODE -ne 0) {
    throw "OpenLessDock compilation failed with exit code $LASTEXITCODE"
}

# Clean up legacy startup/desktop shortcuts so only one floating dock launches at sign-in
$startup = [Environment]::GetFolderPath("Startup")
$desktop = [Environment]::GetFolderPath("Desktop")
foreach ($legacy in @(
    (Join-Path $startup "OpenLessTouch.lnk"),
    (Join-Path $startup "OpenLessVoiceFloat.lnk"),
    (Join-Path $startup "OpenLess 悬浮语音.lnk"),
    (Join-Path $desktop "OpenLess 触摸屏插件设置.lnk"),
    (Join-Path $desktop "OpenLessVoiceFloat.lnk"),
    (Join-Path $desktop "OpenLess 悬浮语音.lnk")
)) {
    if (Test-Path $legacy) {
        Remove-Item -Path $legacy -Force -ErrorAction SilentlyContinue
    }
}

$shell = New-Object -ComObject WScript.Shell

$startupLnk = Join-Path $startup "OpenLessDock.lnk"
$lnk = $shell.CreateShortcut($startupLnk)
$lnk.TargetPath = $exe
$lnk.WorkingDirectory = $outDir
$lnk.Description = "OpenLess Dock v0.1.0"
$lnk.Save()

$deskLnk = Join-Path $desktop "OpenLess Dock Settings.lnk"
$desk = $shell.CreateShortcut($deskLnk)
$desk.TargetPath = $exe
$desk.Arguments = "--settings"
$desk.WorkingDirectory = $outDir
$desk.Description = "OpenLess Dock v0.1.0 Settings"
$desk.Save()

Start-Process -FilePath $exe
Start-Sleep -Milliseconds 900

$proc = Get-Process -Name OpenLessDock -ErrorAction SilentlyContinue | Select-Object -First 1
$vi = (Get-Item $exe).VersionInfo
Write-Output "Exe=$exe"
Write-Output "Version=$($vi.FileVersion)"
Write-Output "Startup=$startupLnk"
Write-Output "Desktop=$deskLnk"
Write-Output "Config=$(Join-Path $outDir 'config.json')"
if ($proc) {
    Write-Output "PID=$($proc.Id) MemMB=$([math]::Round($proc.WorkingSet64/1MB,1))"
} else {
    throw "OpenLessDock did not stay running after launch."
}
