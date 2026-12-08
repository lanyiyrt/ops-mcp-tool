param(
 [Parameter(Mandatory)][string]$SourceDatabase,
 [Parameter(Mandatory)][string]$SourceWorkspaceId,
 [Parameter(Mandatory)][string]$SourceBusinessUserId,
 [ValidatePattern('^[0-9]+$')][string]$Subject='1',
 [string]$ConfigDirectory
)
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'crypto-helper.ps1')
if (!$ConfigDirectory) { $ConfigDirectory=Join-Path $script:InspectionRoot 'data/inspection-mock-v2' }
$source=[IO.Path]::GetFullPath($SourceDatabase)
if ($source.EndsWith('.mv.db')) { $source=$source.Substring(0,$source.Length-6) }
if (!(Test-Path -LiteralPath ($source+'.mv.db'))) { throw 'Source H2 database does not exist.' }
$targetConfig=(Resolve-Path -LiteralPath (Join-Path $ConfigDirectory 'mcp.properties')).Path
$backup=Join-Path $script:InspectionRoot ('data/inspection-v1-backup/'+[DateTime]::Now.ToString('yyyyMMddHHmmss'))
New-Item -ItemType Directory -Path $backup -Force | Out-Null
Copy-Item -LiteralPath ($source+'.mv.db') -Destination (Join-Path $backup 'inspection.mv.db')
Invoke-InspectionAdmin -Arguments @('migrate',$source,$targetConfig,$SourceWorkspaceId,$SourceBusinessUserId,$Subject)
Write-Output "Source backup retained: $backup"