param([string]$ConfigDirectory,[string]$BaseUrl='http://127.0.0.1:18090',[string]$Subject,[int]$ExpectedModuleCount=60,[switch]$ScriptCapabilities,[switch]$RealTimePolling,[ValidateSet('COMPLETED','PENDING','FAILED')][string]$ExpectedPollOutcome='COMPLETED')
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'crypto-helper.ps1')
if (!$ConfigDirectory) { $ConfigDirectory=Join-Path $script:InspectionRoot 'data/inspection-mock-v3' }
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
    $request=[Net.HttpWebRequest]::Create($BaseUrl.TrimEnd('/')+'/mcp/inspection');$request.Proxy=$null;$request.Method='POST';$request.ContentType='application/json';$request.Timeout=60000;$request.Headers['Authorization']='Bearer '+$config['inspection.service-token'];$request.ContentLength=$bytes.Length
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
if ($config['inspection.api-version'] -ne '3') { throw 'Use test-mock-http-v22.ps1 for API v2; this test requires API v3.' }
if ($ScriptCapabilities) { Write-Output 'V3 only mocks task acceptance/results; script/report lifecycle checks were removed.' }
$tools=Invoke-InspectionRpc 'tools/list' @{}
$expected=4;if($config['inspection.catalog-tool-enabled'] -ne 'false'){$expected=5}
Assert-Inspection (@($tools.tools).Count -eq $expected) 'Expected four business tools and optional read-only catalog.'
if($expected -eq 4){throw 'This catalog verification requires inspection.catalog-tool-enabled=true.'}
$all=@();$cursor=''
do {
    $arguments=@{page_size=20};if($cursor){$arguments.cursor=$cursor}
    $page=Call-InspectionTool 'list_inspection_items' $arguments
    $all+=@($page.data.items);$cursor=$page.data.next_cursor
}while($cursor)
Assert-Inspection ($all.Count -eq $ExpectedModuleCount) 'Unexpected full module count; check the pinned Excel.'
$subdb=@($all|Where-Object {$_.module_id -ceq 'SUBDB'})
Assert-Inspection ($subdb.Count -eq 1 -and $subdb[0].backend_value -ceq 'SUBDB数据库') 'SUBDB must map to the ANSWER column.'
$negative=Call-InspectionTool 'create_inspection_schedule' @{inspection_items=@('Redis')} -AllowFailure
Assert-Inspection ($negative.code -eq 'NEEDS_INPUT') 'Missing cron must not create.'
$invalid=Call-InspectionTool 'start_inspection' @{inspection_items=@('SUBDB')} -AllowFailure
Assert-Inspection ($invalid.code -eq 'MODULE_NOT_SUPPORTED') 'Question column must not be submitted as answer.'
$forged=Call-InspectionTool 'start_inspection' @{inspection_items=@('Redis');user_id='other'} -AllowFailure
Assert-Inspection ($forged.code -eq 'INVALID_ARGUMENTS') 'Model-supplied identity must be rejected.'
$badWait=Call-InspectionTool 'get_inspection_task' @{task_id='invalid';wait_seconds=1} -AllowFailure
Assert-Inspection ($badWait.code -eq 'INVALID_ARGUMENTS') 'Only zero or fifteen seconds may be requested.'
$run=Call-InspectionTool 'start_inspection' @{inspection_items=@('SUBDB数据库','Redis')}
$runId=$run.data.task_id
Assert-Inspection ($run.data.status -eq 'CREATED' -and $run.message -eq '巡检任务已经创建') 'Creation must only acknowledge task creation.'
Assert-Inspection ($run.data.recipient_count -ge 1 -and $run.data.mock) 'Expected recipients and explicit Mock marker.'
$state=Call-InspectionTool 'get_inspection_task' @{task_id=$runId}
Assert-Inspection ($state.data.progress_mode -eq 'TIME_BASED' -and !$state.data.real_email_sent -and !$state.data.scripts_executed) 'Expected thin time-based Mock, no execution or email.'
$cron='0 0 9 * * *';if($page.data.cron_dialect -eq 'UNIX_5'){$cron='0 9 * * *'}
$plan=Call-InspectionTool 'create_inspection_schedule' @{inspection_items=@('Redis');cron_expression=$cron}
Assert-Inspection ($plan.data.status -eq 'CREATED' -and !$plan.data.automatic_trigger) 'Plan must not trigger automatically.'
$found=$false;$cursor=''
do {
    $arguments=@{page_size=100};if($cursor){$arguments.cursor=$cursor}
    $plans=Call-InspectionTool 'list_inspection_tasks' $arguments
    foreach($item in @($plans.data.items)){if($item.task_id -eq $plan.data.task_id){$found=$true}}
    $cursor=$plans.data.next_cursor
}while($cursor)
Assert-Inspection ($found -and $plans.data.history_scope -eq 'ORIGINAL_SCHEDULED_TASKS') 'Plan must be queryable in original-table scope.'
Write-Output ('V3 quick HTTP verification passed: tools='+$expected+', modules='+$all.Count+', answer mapping, identity/cron/wait validation.')
Write-Output ('Run created: '+$runId+'; plan inserted and listed: '+$plan.data.task_id+'; recipients='+$run.data.recipient_count)
if($RealTimePolling){
    $pollRun=Call-InspectionTool 'start_inspection' @{inspection_items=@('SUBDB数据库')}
    $pollId=$pollRun.data.task_id;$observed=@();$last=$null
    for($attempt=1;$attempt -le 6;$attempt++){
        $timer=[Diagnostics.Stopwatch]::StartNew()
        $last=Call-InspectionTool 'get_inspection_task' @{task_id=$pollId;wait_seconds=15} -AllowFailure
        $timer.Stop()
        Assert-Inspection ($timer.Elapsed.TotalSeconds -ge 14.8) 'Polling must wait fifteen seconds before query.'
        $stateName=$last.code;if($last.ok){$stateName=$last.data.execution_state}
        $observed+=@{attempt=$attempt;elapsed_seconds=[Math]::Round($timer.Elapsed.TotalSeconds,2);state=$stateName}
        Write-Output ('Poll '+$attempt+'/6: '+$stateName+'; call seconds='+[Math]::Round($timer.Elapsed.TotalSeconds,2))
        if($last.ok -and $last.data.terminal){break}
        if(!$last.ok -and $last.code -ne 'DEPENDENCY_UNAVAILABLE'){throw ('Polling stopped on '+$last.code)}
    }
    Assert-Inspection ($last.ok -and $last.data.execution_state -eq $ExpectedPollOutcome) 'Final state did not match selected Mock scenario.'
    if($ExpectedPollOutcome -eq 'PENDING'){Assert-Inspection ($observed.Count -eq 6) 'Pending scenario must stop after exactly six queries.'}
    $record=@{task_id=$pollId;observed_at=[DateTimeOffset]::UtcNow.ToString('o');expected=$ExpectedPollOutcome;attempts=$observed;backend_task_cancelled=$false}
    $resultPath=Join-Path $ConfigDirectory 'polling-verification.json'
    [IO.File]::WriteAllText($resultPath,($record|ConvertTo-Json -Depth 10),[Text.UTF8Encoding]::new($false))
    Write-Output ('Real-time polling verification passed: '+$pollId+'; attempts='+$observed.Count+'; task was not cancelled.')
    Write-Output ('Saved timing evidence: '+$resultPath)
}
Write-Output ('Knowledge sources: modules='+$config['inspection.modules.provider']+', users='+$config['inspection.profile.provider']+'. No real inspection, AI or mail.')
