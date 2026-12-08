param([string]$OutputDirectory,[ValidateRange(1,65535)][int]$Port=18090)
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'runtime-helper.ps1')
if(!$OutputDirectory){$OutputDirectory=Join-Path $script:InspectionRoot 'data/inspection-mock-v31'}
$output=[IO.Path]::GetFullPath($OutputDirectory)
if(Test-Path -LiteralPath (Join-Path $output 'mcp.properties')){throw 'Configuration already exists. Reuse it or select another OutputDirectory; no files were overwritten.'}
$token=$env:OPS_INSPECTION_SERVICE_TOKEN
if(!$token){
 $bytes=New-Object byte[] 32;$generator=[Security.Cryptography.RandomNumberGenerator]::Create()
 try{$generator.GetBytes($bytes)}finally{$generator.Dispose()}
 $token=[Convert]::ToBase64String($bytes).TrimEnd('=').Replace('+','-').Replace('/','_')
}
if($token.Contains("`r") -or $token.Contains("`n") -or $token.Contains('\') -or $token -match '^\s|\s$'){throw 'Service token must not contain newlines, backslashes or leading/trailing whitespace.'}
New-Item -ItemType Directory -Force -Path $output | Out-Null
$unix=$output.Replace('\','/')
Write-InspectionProperties (Join-Path $output 'mcp.properties') @(
 'inspection.enabled=true','inspection.api-version=4','inspection.mode=MOCK',"server.port=$Port",
 "inspection.service-token=$token",'inspection.task-id-format=SHORT_10','inspection.max-recipients=20',
 "inspection.jdbc-url=jdbc:h2:file:$unix/inspection",'inspection.jdbc-username=sa','inspection.initialize-mock-schema=true',
 'inspection.timezone=Asia/Shanghai','inspection.mock.cron-dialect=SPRING_6',
 'inspection.mock.completion-delay-seconds=30','inspection.mock.outcome=COMPLETED',
 'inspection.mock.create-behavior=ACCEPT','inspection.mock.transient-query-errors=0'
)
$connection=@{name='ops-inspection';transport='streamable_http';url="http://127.0.0.1:$Port/mcp/inspection";headers=@{Authorization="Bearer $token"}}|ConvertTo-Json -Depth 4
[IO.File]::WriteAllText((Join-Path $output 'connection.json'),$connection,[Text.UTF8Encoding]::new($false))
Write-Output "Initialized v3.1 minimal Mock configuration: $output"
Write-Output 'Generated only mcp.properties and connection.json. No Excel, user mapping, signing key or MateClaw config.'
Write-Output 'Bind both knowledge bases to the Agent in MateClaw. Skill supplies user_id, module answers and all emails.'
