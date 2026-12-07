param([string]$Destination = "dist/gateway")
$ErrorActionPreference = "Stop"
Set-Location (Split-Path $PSScriptRoot -Parent)
& mvn -B -ntp verify
if ($LASTEXITCODE -ne 0) { throw "Build failed" }
New-Item -ItemType Directory -Force "$Destination/lib", "$Destination/plugins", "$Destination/bin" | Out-Null
# Install reactor artifacts so the standalone dependency-copy invocation can resolve them.
& mvn -B -ntp install -DskipTests
if ($LASTEXITCODE -ne 0) { throw "Install failed" }
$lib = [System.IO.Path]::GetFullPath("$Destination/lib")
& mvn -B -ntp -pl gateway-cli dependency:copy-dependencies -DincludeScope=runtime "-DoutputDirectory=$lib"
if ($LASTEXITCODE -ne 0) { throw "Dependency copy failed" }
Copy-Item gateway-cli/target/gateway-cli-0.1.0.jar "$Destination/lib/"
Copy-Item mock-upstream-server/target/mock-upstream-server-0.1.0.jar "$Destination/lib/"
Copy-Item config,examples -Destination $Destination -Recurse -Force
Copy-Item bin/* -Destination "$Destination/bin/" -Force
Copy-Item LICENSE,THIRD-PARTY-NOTICES.md,README.md -Destination $Destination -Force
Write-Host "Ready: $Destination (completion JAR deliberately separate; see README)"
