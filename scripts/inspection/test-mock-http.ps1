param(
 [string]$ConfigDirectory,[string]$BaseUrl='http://127.0.0.1:18090',[string]$BusinessUserId='y00588523',
 [switch]$RealTimePolling,[ValidateSet('COMPLETED','PENDING','FAILED')][string]$ExpectedPollOutcome='COMPLETED',
 [ValidateSet('Accepted','Unknown','Rejected')][string]$CreationScenario='Accepted'
)
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'mock-client.ps1') -ConfigDirectory $ConfigDirectory -BaseUrl $BaseUrl
$tools=Invoke-InspectionRpc 'tools/list' @{}
$names=@($tools.tools|ForEach-Object {$_.name})
Assert-Inspection ($names.Count -eq 4 -and 'list_inspection_items' -notin $names -and 'resolve_inspection_items' -notin $names) 'Expected exactly four business tools and no catalog tools.'
foreach($name in @('start_inspection','create_inspection_schedule','get_inspection_task','list_inspection_tasks')){Assert-Inspection ($name -in $names) ('Missing '+$name)}
$initialized=Invoke-InspectionRpc 'initialize' @{protocolVersion='2025-11-25';capabilities=@{};clientInfo=@{name='inspection-http-check';version='3.1.0'}}
Assert-Inspection ($initialized.serverInfo.version -eq '3.1.0') 'Expected server release 3.1.0.'
$recipients=@('xx@example.invalid','yyy@example.invalid')
$runArgs=@{user_id=$BusinessUserId;inspection_items=@('SUBDB数据库','Redis');recipient_emails=$recipients}
if($CreationScenario -ne 'Accepted'){
 $result=Call-InspectionTool 'start_inspection' $runArgs -AllowFailure
 if($CreationScenario -eq 'Unknown'){
  Assert-Inspection ($result.code -eq 'SUBMIT_UNKNOWN' -and $result.data.user_id -eq $BusinessUserId -and $result.data.task_id) 'Expected unknown receipt preserving the original user/task ID.'
  $state=Call-InspectionTool 'get_inspection_task' @{user_id=$BusinessUserId;task_id=$result.data.task_id}
  Assert-Inspection ($state.data.task_id -eq $result.data.task_id) 'Original task must be queryable without recreating.'
 } else {Assert-Inspection ($result.code -eq 'BACKEND_REJECTED') 'Expected explicit creation rejection.'}
 Write-Output ('V3.1 creation scenario passed: '+$CreationScenario)
 return
}
$missing=Call-InspectionTool 'start_inspection' @{inspection_items=@('Redis');recipient_emails=$recipients} -AllowFailure
Assert-Inspection ($missing.code -eq 'NEEDS_INPUT') 'Missing explicit user_id must not create.'
$missingCron=Call-InspectionTool 'create_inspection_schedule' $runArgs -AllowFailure
Assert-Inspection ($missingCron.code -eq 'NEEDS_INPUT') 'Missing cron must not create.'
$invalid=Call-InspectionTool 'start_inspection' @{user_id=$BusinessUserId;inspection_items=@('Redis');recipient_emails=@('valid@example.invalid','bad')} -AllowFailure
Assert-Inspection ($invalid.code -eq 'RECIPIENTS_INVALID') 'One invalid address must block all recipients.'
$badWait=Call-InspectionTool 'get_inspection_task' @{user_id=$BusinessUserId;task_id='invalid';wait_seconds=1} -AllowFailure
Assert-Inspection ($badWait.code -eq 'INVALID_ARGUMENTS') 'Only zero or fifteen seconds may be requested.'
# This is the compatibility field sent by old MateClaw wrappers, deliberately not a valid JWT.
$runArgs['__mateclaw_token__']='legacy-reserved-field-ignored'
$run=Call-InspectionTool 'start_inspection' $runArgs
$runId=$run.data.task_id
Assert-Inspection ($run.data.status -eq 'CREATED' -and $run.message -eq '巡检任务已经创建' -and $run.data.user_id -eq $BusinessUserId -and $run.data.recipient_count -eq 2) 'Expected creation acknowledgment with passed user and both recipients.'
$state=Call-InspectionTool 'get_inspection_task' @{user_id=$BusinessUserId;task_id=$runId}
Assert-Inspection ($state.data.progress_mode -eq 'TIME_BASED' -and !$state.data.real_email_sent -and !$state.data.scripts_executed) 'Expected thin time-based Mock.'
$cron='0 0 9 * * *';if($config['inspection.mock.cron-dialect'] -eq 'UNIX_5'){$cron='0 9 * * *'}
$plan=Call-InspectionTool 'create_inspection_schedule' @{user_id=$BusinessUserId;inspection_items=@('Redis');recipient_emails=$recipients;cron_expression=$cron}
Assert-Inspection ($plan.data.status -eq 'CREATED' -and !$plan.data.automatic_trigger) 'Plan must not automatically run.'
$found=$false;$cursor=''
do{
 $argsForPage=@{user_id=$BusinessUserId;page_size=100};if($cursor){$argsForPage.cursor=$cursor}
 $plans=Call-InspectionTool 'list_inspection_tasks' $argsForPage
 foreach($item in @($plans.data.items)){if($item.task_id -eq $plan.data.task_id){$found=$true}}
 $cursor=$plans.data.next_cursor
}while($cursor)
Assert-Inspection ($found -and $plans.data.history_scope -eq 'ORIGINAL_SCHEDULED_TASKS') 'Plan must be listed from original-table scope.'
$other=Call-InspectionTool 'get_inspection_task' @{user_id=($BusinessUserId+'-other');task_id=$runId} -AllowFailure
Assert-Inspection ($other.code -eq 'NOT_FOUND_OR_FORBIDDEN') 'Query must filter by the supplied business account.'
Write-Output 'V3.1 quick HTTP verification passed: four tools, explicit account/emails, argument checks, reserved field compatibility, schedule insert/list.'
Write-Output ('Run='+$runId+'; plan='+$plan.data.task_id+'; recipients=2. No Wiki, local Excel or signed user JWT required.')
if($RealTimePolling){
 $pollRun=Call-InspectionTool 'start_inspection' @{user_id=$BusinessUserId;inspection_items=@('SUBDB数据库');recipient_emails=$recipients}
 $pollId=$pollRun.data.task_id;$observed=@();$last=$null
 for($attempt=1;$attempt -le 6;$attempt++){
  $timer=[Diagnostics.Stopwatch]::StartNew()
  $last=Call-InspectionTool 'get_inspection_task' @{user_id=$BusinessUserId;task_id=$pollId;wait_seconds=15} -AllowFailure
  $timer.Stop();Assert-Inspection ($timer.Elapsed.TotalSeconds -ge 14.8) 'Polling must wait fifteen seconds before query.'
  $stateName=$last.code;if($last.ok){$stateName=$last.data.execution_state}
  $observed+=@{attempt=$attempt;elapsed_seconds=[Math]::Round($timer.Elapsed.TotalSeconds,2);state=$stateName}
  Write-Output ('Poll '+$attempt+'/6: '+$stateName+'; seconds='+[Math]::Round($timer.Elapsed.TotalSeconds,2))
  if($last.ok -and $last.data.terminal){break}
  if(!$last.ok -and $last.code -ne 'DEPENDENCY_UNAVAILABLE'){throw ('Polling stopped on '+$last.code)}
 }
 Assert-Inspection ($last.ok -and $last.data.execution_state -eq $ExpectedPollOutcome) 'Final state did not match the selected Mock scenario.'
 if($ExpectedPollOutcome -eq 'PENDING'){Assert-Inspection ($observed.Count -eq 6) 'Pending scenario must stop at six queries.'}
 $record=@{user_id=$BusinessUserId;task_id=$pollId;observed_at=[DateTimeOffset]::UtcNow.ToString('o');expected=$ExpectedPollOutcome;attempts=$observed;backend_task_cancelled=$false}
 $resultPath=Join-Path $ConfigDirectory 'polling-verification.json'
 [IO.File]::WriteAllText($resultPath,($record|ConvertTo-Json -Depth 10),[Text.UTF8Encoding]::new($false))
 Write-Output ('Real-time polling verification passed: '+$pollId+'; attempts='+$observed.Count+'; evidence='+$resultPath)
}
