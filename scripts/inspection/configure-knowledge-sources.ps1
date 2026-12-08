param(
 [Parameter(Mandatory)][ValidatePattern('^[0-9]+$')][string]$ModulesKbId,
 [Parameter(Mandatory)][ValidatePattern('^[0-9]+$')][string]$ModulesRawId,
 [Parameter(Mandatory)][ValidatePattern('^[0-9]+$')][string]$ProfileKbId,
 [Parameter(Mandatory)][ValidatePattern('^[0-9]+$')][string]$ProfileRawId,
 [ValidatePattern('^[0-9]+$')][string]$WikiWorkspaceId='1',
 [string]$WikiBaseUrl='http://127.0.0.1:18088',
 [string]$ProfileSheet='users',
 [string]$ProfileUserIdColumn='user_id', [string]$ProfileEmailsColumn='emails', [string]$ProfileEnabledColumn='enabled',
 [string]$ConfigDirectory
)
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'crypto-helper.ps1')
if (!$ConfigDirectory) { $ConfigDirectory=Join-Path $script:InspectionRoot 'data/inspection-mock-v3' }
$file=Join-Path $ConfigDirectory 'mcp.properties';$values=Read-InspectionProperties $file
if($values['inspection.api-version'] -eq '4'){throw 'V3.1 reads knowledge through Skill. Bind the two knowledge bases to the Agent; do not configure Wiki access on MCP.'}
$authorization=$env:OPS_WIKI_AUTHORIZATION
if (!$authorization) {
    $secure=Read-Host 'Wiki service PAT or JWT (hidden input)' -AsSecureString
    $pointer=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { $authorization=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer) } finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
}
if (!$authorization -or $authorization.Contains("`n") -or $authorization.Contains("`r")) { throw 'A valid Wiki reading credential is required.' }
if (!$authorization.StartsWith('Bearer ')) { $authorization='Bearer '+$authorization }
$updates=@{
 'inspection.modules.provider'='MATECLAW_WIKI_EXCEL';'inspection.modules.kb-name'='智能运维-巡检模块';'inspection.modules.kb-id'=$ModulesKbId;'inspection.modules.raw-id'=$ModulesRawId;
 'inspection.profile.provider'='MATECLAW_WIKI_EXCEL';'inspection.profile.kb-name'='智能运维-用户信息';'inspection.profile.kb-id'=$ProfileKbId;'inspection.profile.raw-id'=$ProfileRawId;'inspection.profile.sheet'=$ProfileSheet;
 'inspection.profile.user-id-column'=$ProfileUserIdColumn;'inspection.profile.emails-column'=$ProfileEmailsColumn;'inspection.profile.enabled-column'=$ProfileEnabledColumn;
 'inspection.knowledge.base-url'=$WikiBaseUrl.TrimEnd('/');'inspection.knowledge.workspace-id'=$WikiWorkspaceId;'inspection.knowledge.authorization'=$authorization
}
$lines=@([IO.File]::ReadAllLines((Resolve-Path -LiteralPath $file).Path) | Where-Object {
    $keep=$true;if ($_ -match '^([^=]+)=') { if ($updates.ContainsKey($Matches[1])) { $keep=$false } };$keep
})
foreach($key in ($updates.Keys|Sort-Object)) { $lines += "$key=$($updates[$key])" }
Copy-Item -LiteralPath $file -Destination ($file+'.before-wiki.'+[DateTime]::Now.ToString('yyyyMMddHHmmss'))
Write-InspectionProperties (Resolve-Path -LiteralPath $file).Path $lines
Write-Output 'Pinned Wiki sources configured. Restart MCP; execution mode remains unchanged. Credentials were not printed.'
