# Downloads the bundled VPN core (sing-box.exe + wintun.dll) from the repository's
# "core" release into src\Foxify.App\Assets\Core.
param(
    [string]$Owner = $(if ($env:FOXIFY_REPO_OWNER) { $env:FOXIFY_REPO_OWNER } else { "fusagein" }),
    [string]$Repo  = $(if ($env:FOXIFY_REPO_NAME) { $env:FOXIFY_REPO_NAME } else { "Foxify" }),
    [string]$Tag   = $(if ($env:FOXIFY_CORE_TAG) { $env:FOXIFY_CORE_TAG } else { "core-v1" })
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$dest = Join-Path $root "src\Foxify.App\Assets\Core"
New-Item -ItemType Directory -Force -Path $dest | Out-Null

Write-Host "Foxify core ($Tag)"
foreach ($name in @("sing-box.exe", "wintun.dll")) {
    $target = Join-Path $dest $name
    if ((Test-Path $target) -and ((Get-Item $target).Length -gt 0)) {
        Write-Host "  $name already present"
        continue
    }
    $url = "https://github.com/$Owner/$Repo/releases/download/$Tag/$name"
    Write-Host "  fetching $url"
    Invoke-WebRequest -Uri $url -OutFile $target -UseBasicParsing
}
Write-Host "Done. Files in $dest"
Get-ChildItem $dest | Format-Table Name, Length
