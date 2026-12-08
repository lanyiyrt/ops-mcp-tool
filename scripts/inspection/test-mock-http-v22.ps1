param([string]$ConfigDirectory,[string]$BaseUrl='http://127.0.0.1:18090',[string]$Subject,[int]$ExpectedModuleCount=60,[switch]$ScriptCapabilities)
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'crypto-helper.ps1')
if (!$ConfigDirectory) { $ConfigDirectory=Join-Path $script:InspectionRoot 'data/inspection-mock-v2' }
$config=Read-InspectionProperties (Join-Path $ConfigDirectory 'mcp.properties')
$mate=Read-InspectionProperties (Join-Path $ConfigDirectory 'mateclaw-inspection.properties')
if ($config['inspection.mode'] -ne 'MOCK') { throw 'This verification script only runs against MOCK.' }
if (!$Subject) { $Subject=$config['inspection.subjects[0].subject'] }
$private=$mate['mateclaw.mcp.identity-forward.token.private-key-pem'] -replace '-----BEGIN [^-]+-----|-----END [^-]+-----|\\n|\s',''
function ConvertTo-InspectionB64([string]$Text) { [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($Text)).TrimEnd('=').Replace('+','-').Replace('/','_') }
function New-InspectionToken {
    $now=[DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
    $header=ConvertTo-InspectionB64 (@{alg='RS256';typ='JWT';kid='mateclaw-mcp-1'}|ConvertTo-Json -Compress)
    $payload=ConvertTo-InspectionB64 (@{iss='mateclaw';sub=[string]$Subject;aud='ops-inspection';trust='authenticated';channel_type='web';jti=[Guid]::NewGuid().ToString();iat=$now;exp=$now+60}|ConvertTo-Json -Compress)
    $inputValue=$header+'.'+$payload
    $signature=Invoke-InspectionCrypto -Mode sign -InputLines @($private,$inputValue)
    $inputValue+'.'+$signature
}
function Invoke-InspectionRpc([string]$Method,[hashtable]$Parameters) {
    $json=@{jsonrpc='2.0';id=[Guid]::NewGuid().ToString();method=$Method;params=$Parameters}|ConvertTo-Json -Depth 30 -Compress
    $bytes=[Text.Encoding]::UTF8.GetBytes($json)
    $request=[Net.HttpWebRequest]::Create($BaseUrl.TrimEnd('/')+'/mcp/inspection');$request.Proxy=$null;$request.Method='POST';$request.ContentType='application/json';$request.Timeout=30000;$request.Headers['Authorization']='Bearer '+$config['inspection.service-token'];$request.ContentLength=$bytes.Length
    $stream=$request.GetRequestStream();try{$stream.Write($bytes,0,$bytes.Length)}finally{$stream.Dispose()}
    $response=$request.GetResponse();try{$reader=[IO.StreamReader]::new($response.GetResponseStream(),[Text.Encoding]::UTF8);try{$result=$reader.ReadToEnd()|ConvertFrom-Json}finally{$reader.Dispose()}}finally{$response.Dispose()}
    if($result.error){throw ('MCP protocol error: '+$result.error.message)}
    $result.result
}
function Call-InspectionTool {
    param([string]$Name,[hashtable]$Arguments=@{},[switch]$AllowFailure)
    $inputArgs=@{};foreach($key in $Arguments.Keys){$inputArgs[$key]=$Arguments[$key]};$inputArgs['__mateclaw_token__']=New-InspectionToken
    $rpc=Invoke-InspectionRpc 'tools/call' @{name=$Name;arguments=$inputArgs}
    $result=$rpc.structuredContent
    if(!$result){$result=$rpc.content[0].text|ConvertFrom-Json}
    if(!$AllowFailure -and !$result.ok){throw ('Tool failed: '+$Name+' / '+$result.code+' / '+$result.message)}
    $result
}
function Assert-Inspection([bool]$Condition,[string]$Message){if(!$Condition){throw $Message}}
$tools=Invoke-InspectionRpc 'tools/list' @{}
Assert-Inspection (@($tools.tools).Count -eq 8) 'Expected exactly eight v2.2 tools.'
$catalog=Call-InspectionTool 'list_inspection_items' @{page_size=100}
Assert-Inspection ($catalog.data.total -eq $ExpectedModuleCount) 'Unexpected module count; check the pinned Excel source.'
$subdb=@($catalog.data.items|Where-Object {$_.module_id -ceq 'SUBDB'})
Assert-Inspection ($subdb.Count -eq 1 -and $subdb[0].backend_value -ceq 'SUBDB数据库') 'SUBDB must map to the answer column.'
$exact=Call-InspectionTool 'resolve_inspection_items' @{query='upmdb'}
Assert-Inspection ($exact.data.total -eq 1 -and $exact.data.items[0].module_id -ceq 'upmdb') 'Case-sensitive exact match failed.'
$negative=Call-InspectionTool 'create_inspection_schedule' @{request_id=[Guid]::NewGuid().ToString();module_ids=@('Redis');catalog_version=$catalog.data.catalog_version} -AllowFailure
Assert-Inspection ($negative.code -eq 'NEEDS_INPUT') 'Incomplete schedule should not create.'
$runArgs=@{request_id=[Guid]::NewGuid().ToString();module_ids=@('SUBDB','Redis');catalog_version=$catalog.data.catalog_version}
$run=Call-InspectionTool 'start_inspection' $runArgs
$runId=$run.data.task_id
$duplicate=Call-InspectionTool 'start_inspection' $runArgs
Assert-Inspection ($duplicate.code -eq 'ALREADY_SUBMITTED' -and $duplicate.data.task_id -eq $runId) 'Duplicate submission created another task.'
$conflict=@{};foreach($key in $runArgs.Keys){$conflict[$key]=$runArgs[$key]};$conflict.module_ids=@('Kafka')
$bad=Call-InspectionTool 'start_inspection' $conflict -AllowFailure
Assert-Inspection ($bad.code -eq 'REQUEST_CONFLICT') 'Changed input with same request_id must conflict.'
for($i=0;$i -lt 4;$i++){$state=Call-InspectionTool 'get_inspection_task' @{request_id=$runArgs.request_id}}
Assert-Inspection ($state.data.receipt.status -eq 'MOCK_COMPLETED') 'Expected completed query-driven simulation.'
Assert-Inspection (!$state.data.receipt.real_email_sent -and !$state.data.receipt.ai_model_called) 'Mock must not call real AI or email.'
$report=Call-InspectionTool 'get_inspection_report' @{task_id=$runId;format='HTML'}
Assert-Inspection ($report.data.content.Contains('SUBDB数据库') -and $report.data.content.Contains('MOCK')) 'Expected synthetic module HTML report.'
Assert-Inspection ($report.data.recipient_count -ge 1) 'Expected all recipients in report receipt.'
$planArgs=@{request_id=[Guid]::NewGuid().ToString();module_ids=@('Redis','Kafka');catalog_version=$catalog.data.catalog_version;schedule_spec=@{type='DAILY';time='09:00'}}
$plan=Call-InspectionTool 'create_inspection_schedule' $planArgs
$planId=$plan.data.task_id
Assert-Inspection (!$plan.data.receipt.automatic_trigger -and $plan.data.receipt.status -eq 'MOCK_CREATED') 'Mock plan must not auto-trigger.'
$triggerArgs=@{request_id=[Guid]::NewGuid().ToString();task_id=$planId}
$child=Call-InspectionTool 'trigger_mock_inspection_schedule' $triggerArgs
$childAgain=Call-InspectionTool 'trigger_mock_inspection_schedule' $triggerArgs
Assert-Inspection ($childAgain.data.task_id -eq $child.data.task_id -and $child.data.receipt.parent_plan_id -eq $planId) 'Trigger deduplication/parent relation failed.'
$another=Call-InspectionTool 'trigger_mock_inspection_schedule' @{request_id=[Guid]::NewGuid().ToString();task_id=$planId}
Assert-Inspection ($another.data.task_id -ne $child.data.task_id) 'A new explicit trigger must create a new execution.'
Write-Output 'Eight tools, 60 real modules, answer mapping, case matching, validation, request_id deduplication/conflict: passed.'
Write-Output "Mock execution and HTML report verified: $runId"
Write-Output "Mock plan and two explicit child runs verified: $planId"
Write-Output ('Recipient snapshot count: '+$report.data.recipient_count+'; no real AI/email calls.')
Write-Output ('Sources: modules='+$config['inspection.modules.provider']+', users='+$config['inspection.profile.provider']+'. This run creates 4 persisted records.')