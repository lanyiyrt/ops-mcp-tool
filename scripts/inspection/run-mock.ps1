param([string]$Config,[string]$Jar,[ValidateRange(0,65535)][int]$Port=0,[string]$ListenAddress='127.0.0.1')
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'runtime-helper.ps1')
if(!$Config){$Config=Join-Path $script:InspectionRoot 'data/inspection-mock-v31/mcp.properties'}
if(!$Jar){$Jar=Join-Path $script:InspectionRoot 'target/inspection-standalone/ops-inspection-mcp.jar'}
$configPath=(Resolve-Path -LiteralPath $Config).Path.Replace('\','/')
$launchArgs=@('-Dloader.main=com.szse.mcpserver.inspection.mock.InspectionMockLauncher','-cp',$Jar,'org.springframework.boot.loader.launch.PropertiesLauncher',"--spring.config.additional-location=file:$configPath","--server.address=$ListenAddress")
if($Port -gt 0){$launchArgs+="--server.port=$Port"}
& (Get-InspectionJava) @launchArgs
if($LASTEXITCODE -ne 0){throw "Mock service exited with code $LASTEXITCODE"}
