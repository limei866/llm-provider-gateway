<#
.SYNOPSIS
    Builds the runnable dist/ directory: launcher, shaded CLI jar, config and plugin slot.
.DESCRIPTION
    Runs a Maven package build, then copies bin/, the shaded CLI jar, config/gateway.yml and the
    completion extension (when it has been built) into dist/. The launcher sets -Dapp.home to the
    dist root so a relative pluginsDir resolves next to the distribution, not the current directory.
#>
[CmdletBinding()]
param(
    [string]$DistDir
)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$root = Split-Path -Parent $PSScriptRoot
if (-not $DistDir) {
    $DistDir = Join-Path $root "dist"
}

function Test-ProviderJar([string]$Path) {
    try {
        $zip = [System.IO.Compression.ZipFile]::OpenRead($Path)
        try {
            return $null -ne $zip.GetEntry("META-INF/services/io.llmgw.spi.LlmProvider")
        } finally {
            $zip.Dispose()
        }
    } catch {
        return $false
    }
}

Push-Location $root
try {
    Write-Host "building modules"
    mvn -B -ntp -DskipTests package
    if ($LASTEXITCODE -ne 0) {
        throw "mvn package failed with exit code $LASTEXITCODE"
    }

    if (Test-Path $DistDir) {
        Remove-Item -Recurse -Force $DistDir
    }
    foreach ($dir in "bin", "lib", "plugins", "config", "samples") {
        New-Item -ItemType Directory -Path (Join-Path $DistDir $dir) | Out-Null
    }

    Copy-Item (Join-Path $root "bin\gateway.cmd") (Join-Path $DistDir "bin")
    Copy-Item (Join-Path $root "bin\gateway.sh") (Join-Path $DistDir "bin")
    Copy-Item (Join-Path $root "gateway-cli\target\gateway-cli-0.1.0-all.jar") (Join-Path $DistDir "lib")
    Copy-Item (Join-Path $root "config\gateway.yml") (Join-Path $DistDir "config")

    $extension = Join-Path $root "gateway-provider-completion\target\gateway-provider-completion-0.1.0.jar"
    if ((Test-Path $extension) -and (Test-ProviderJar $extension)) {
        Copy-Item $extension (Join-Path $DistDir "plugins")
        Write-Host "copied the completion extension into plugins/"
    } else {
        Write-Host "completion extension is not built yet, plugins/ stays empty"
    }

    $samples = Join-Path $root "samples"
    if (Test-Path $samples) {
        Get-ChildItem $samples | Copy-Item -Destination (Join-Path $DistDir "samples") -Recurse
    }

    Write-Host "dist ready: $DistDir"
} finally {
    Pop-Location
}
