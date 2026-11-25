param([string]$Scenario = 'mixed', [int]$Seconds = 180)
$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')
& .\mvnw.cmd -q -DskipTests compile
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -Xms64m -Xmx192m -cp target/classes io.jvmdoctor.demo.DemoApp $Scenario $Seconds
exit $LASTEXITCODE
