# Local verification helper; does not sign or inject a per-user identity.
param([string]$ConfigDirectory,[string]$BaseUrl='http://127.0.0.1:18090')
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'runtime-helper.ps1')
if(!$ConfigDirectory){$ConfigDirectory=Join-Path $script:InspectionRoot 'data/inspection-mock-v31'}
$config=Read-InspectionProperties (Join-Path $ConfigDirectory 'mcp.properties')
if($config['inspection.mode'] -ne 'MOCK' -or $config['inspection.api-version'] -ne '4'){throw 'This helper only verifies release 3.1 Mock (contract 4).'}
function Invoke-InspectionRpc([string]$Method,[hashtable]$Parameters) {
 $json=@{jsonrpc='2.0';id=[Guid]::NewGuid().ToString();method=$Method;params=$Parameters}|ConvertTo-Json -Depth 30 -Compress
 $bytes=[Text.Encoding]::UTF8.GetBytes($json)
 $request=[Net.HttpWebRequest]::Create($BaseUrl.TrimEnd('/')+'/mcp/inspection');$request.Proxy=$null;$request.Method='POST';$request.ContentType='application/json';$request.Timeout=60000
 $request.Headers['Authorization']='Bearer '+$config['inspection.service-token'];$request.ContentLength=$bytes.Length
 $stream=$request.GetRequestStream();try{$stream.Write($bytes,0,$bytes.Length)}finally{$stream.Dispose()}
 $response=$request.GetResponse()
 try{$reader=[IO.StreamReader]::new($response.GetResponseStream(),[Text.Encoding]::UTF8);try{$result=$reader.ReadToEnd()|ConvertFrom-Json}finally{$reader.Dispose()}}finally{$response.Dispose()}
 if($result.error){throw ('MCP protocol error: '+$result.error.message)}
 $result.result
}
function Call-InspectionTool {
 param([string]$Name,[hashtable]$Arguments=@{},[switch]$AllowFailure)
 $rpc=Invoke-InspectionRpc 'tools/call' @{name=$Name;arguments=$Arguments}
 $result=$rpc.structuredContent;if(!$result){$result=$rpc.content[0].text|ConvertFrom-Json}
 if(!$AllowFailure -and !$result.ok){throw ('Tool failed: '+$Name+' / '+$result.code+' / '+$result.message)}
 $result
}
function Assert-Inspection([bool]$Condition,[string]$Message){if(!$Condition){throw $Message}}
