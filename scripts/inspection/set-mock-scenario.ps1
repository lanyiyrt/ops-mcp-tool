param(
 [ValidateSet('Normal','Long','Failure','Transient','Unknown','Reject','Never')][string]$Scenario='Normal',
 [string]$ConfigDirectory
)
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'runtime-helper.ps1')
if(!$ConfigDirectory){$ConfigDirectory=Join-Path $script:InspectionRoot 'data/inspection-mock-v31'}
$file=(Resolve-Path -LiteralPath (Join-Path $ConfigDirectory 'mcp.properties')).Path
$values=Read-InspectionProperties $file
if($values['inspection.mode'] -ne 'MOCK' -or $values['inspection.api-version'] -notin @('3','4')){throw 'This script only changes V3/V3.1 Mock configuration.'}
$updates=@{'inspection.mock.completion-delay-seconds'='30';'inspection.mock.outcome'='COMPLETED';'inspection.mock.create-behavior'='ACCEPT';'inspection.mock.transient-query-errors'='0'}
switch($Scenario){
 'Long' {$updates['inspection.mock.completion-delay-seconds']='180'}
 'Failure' {$updates['inspection.mock.completion-delay-seconds']='15';$updates['inspection.mock.outcome']='FAILED'}
 'Transient' {$updates['inspection.mock.transient-query-errors']='1'}
 'Unknown' {$updates['inspection.mock.create-behavior']='UNKNOWN_AFTER_CREATE'}
 'Reject' {$updates['inspection.mock.create-behavior']='REJECT'}
 'Never' {$updates['inspection.mock.outcome']='NEVER'}
}
$lines=@([IO.File]::ReadAllLines($file)|Where-Object{$keep=$true;if($_ -match '^([^=]+)='){if($updates.ContainsKey($Matches[1])){$keep=$false}};$keep})
foreach($key in ($updates.Keys|Sort-Object)){$lines+="$key=$($updates[$key])"}
Copy-Item -LiteralPath $file -Destination ($file+'.before-scenario.'+[DateTime]::Now.ToString('yyyyMMddHHmmssfff'))
Write-InspectionProperties $file $lines
Write-Output "Mock scenario configured: $Scenario. Restart MCP. Existing tasks keep their original scenario."
