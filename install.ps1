$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$winInstaller = Join-Path $root "windows\install.ps1"
if (-not (Test-Path $winInstaller)) {
    throw "Windows installer not found at $winInstaller"
}
& $winInstaller @args
