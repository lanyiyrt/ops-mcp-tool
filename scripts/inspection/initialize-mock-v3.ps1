param(
    [ValidatePattern('^[0-9]+$')][string] $Subject = '1',
    [ValidatePattern('^[a-zA-Z0-9_.@-]+$')][string] $BusinessUserId = 'y00588523',
    [ValidatePattern('^[a-zA-Z0-9_.-]{1,64}$')][string] $ScopeId = 'inspection-local',
    [string] $ModuleWorkbook,
    [string] $UserWorkbook,
    [string] $OutputDirectory,
    [string] $Jar
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'crypto-helper.ps1')
$root = $script:InspectionRoot
if (!$OutputDirectory) { $OutputDirectory = Join-Path $root 'data/inspection-mock-v3' }
$output = [IO.Path]::GetFullPath($OutputDirectory)
if (Test-Path -LiteralPath (Join-Path $output 'mcp.properties')) { throw 'Configuration exists. Reuse it; choose a new OutputDirectory to initialize another environment.' }
if (!$ModuleWorkbook) { $ModuleWorkbook = Join-Path (Split-Path -Parent $root) '智能运维-巡检模块.xlsx' }
$moduleSource = (Resolve-Path -LiteralPath $ModuleWorkbook).Path
if ($UserWorkbook) { $userSource = (Resolve-Path -LiteralPath $UserWorkbook).Path }
if (!$Jar) { $Jar = Join-Path $root 'target/mcpserver-inspection-v3.jar' }
if (!(Test-Path -LiteralPath $Jar)) { throw 'Build the v3.0 MCP jar first.' }
New-Item -ItemType Directory -Force $output | Out-Null
$keys = @{}
# Reuse the previous local signing pair and service token; do not rotate keys used by other MCPs.
$oldDirectory = Join-Path $root 'data/inspection-mock-v2'
if (!(Test-Path -LiteralPath (Join-Path $oldDirectory 'mateclaw-inspection.properties'))) { $oldDirectory = Join-Path $root 'data/inspection-mock' }
$oldMcp = Join-Path $oldDirectory 'mcp.properties'
$oldMate = Join-Path $oldDirectory 'mateclaw-inspection.properties'
if ((Test-Path -LiteralPath $oldMcp) -and (Test-Path -LiteralPath $oldMate)) {
    $old = Read-InspectionProperties $oldMcp; $mateOld = Read-InspectionProperties $oldMate
    $keys['private'] = $mateOld['mateclaw.mcp.identity-forward.token.private-key-pem']
    $keys['public'] = $old['inspection.public-key-pem']; $keys['token'] = $old['inspection.service-token']
} else {
    foreach ($line in (Invoke-InspectionCrypto -Mode generate)) { if ($line -match '^(private|public|token)=(.*)$') { $keys[$Matches[1]] = $Matches[2] } }
}
if (!$keys['private'] -or !$keys['public'] -or !$keys['token']) { throw 'Missing local signing key pair/service token; existing material was not overwritten.' }
Copy-Item -LiteralPath $moduleSource -Destination (Join-Path $output 'modules.xlsx')
if ($UserWorkbook) { Copy-Item -LiteralPath $userSource -Destination (Join-Path $output 'users.xlsx') }
else { Invoke-InspectionAdmin -Arguments @('fixture',(Join-Path $output 'users.xlsx'),$BusinessUserId) -Jar $Jar }
$unix = $output.Replace('\','/')
$mcp = @(
 'inspection.enabled=true','inspection.api-version=3','inspection.catalog-tool-enabled=true','inspection.task-id-format=SHORT_10','inspection.mode=MOCK',"inspection.scope-id=$ScopeId",
 "inspection.service-token=$($keys['token'])","inspection.public-key-pem=$($keys['public'])",
 "inspection.jdbc-url=jdbc:h2:file:$unix/inspection",'inspection.jdbc-username=sa','inspection.initialize-mock-schema=true',
 'inspection.mock.completion-delay-seconds=30','inspection.mock.outcome=COMPLETED','inspection.mock.create-behavior=ACCEPT','inspection.mock.transient-query-errors=0','inspection.mock.cron-dialect=SPRING_6','inspection.timezone=Asia/Shanghai',
 "inspection.subjects[0].subject=$Subject","inspection.subjects[0].business-user-id=$BusinessUserId",
 'inspection.modules.provider=LOCAL_EXCEL',"inspection.modules.local-path=$unix/modules.xlsx",'inspection.modules.sheet=Sheet1',
 'inspection.modules.key-column=问题','inspection.modules.backend-value-column=答案','inspection.modules.kb-name=智能运维-巡检模块',
 'inspection.profile.provider=LOCAL_EXCEL','inspection.profile.kb-name=智能运维-用户信息',"inspection.profile.local-path=$unix/users.xlsx",'inspection.profile.sheet=users',
 'inspection.profile.user-id-column=user_id','inspection.profile.emails-column=emails','inspection.profile.enabled-column=enabled',
 'inspection.profile.recipient-policy=PLAN_CREATION_SNAPSHOT','inspection.profile.max-recipients=20',
 'inspection.knowledge.base-url=http://127.0.0.1:18088','inspection.knowledge.workspace-id=1'
)
Write-InspectionProperties (Join-Path $output 'mcp.properties') $mcp
Write-InspectionProperties (Join-Path $output 'mateclaw-inspection.properties') @(
 '# Merge with existing identity-forward settings; preserve other servers and signing keys.',
 'mateclaw.mcp.identity-forward.servers[0]=ops-inspection','mateclaw.mcp.identity-forward.token.enabled=true',
 "mateclaw.mcp.identity-forward.token.private-key-pem=$($keys['private'])",'mateclaw.mcp.identity-forward.token.audiences.ops-inspection=ops-inspection'
)
$connection = @{ name='ops-inspection'; transport='streamable_http'; url='http://127.0.0.1:18090/mcp/inspection'; headers=@{Authorization="Bearer $($keys['token'])"} } | ConvertTo-Json -Depth 4
[IO.File]::WriteAllText((Join-Path $output 'connection.json'),$connection,[Text.UTF8Encoding]::new($false))
Write-Output "Initialized v3.0 config: $output"
Write-Output 'Modules: real local Excel copy. Users: supplied workbook or synthetic demo workbook. Execution/email: MOCK.'
Write-Output 'Wiki API has not been configured yet. Use configure-knowledge-sources.ps1 after uploading both workbooks.'