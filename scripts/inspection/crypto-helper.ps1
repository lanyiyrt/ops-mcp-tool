. (Join-Path $PSScriptRoot 'runtime-helper.ps1')
$script:InspectionCryptoSource = Join-Path $PSScriptRoot 'InspectionCrypto.java'
$script:InspectionCryptoClasses = Join-Path $script:InspectionRoot 'target/inspection-crypto'
function Invoke-InspectionCrypto {
    param([ValidateSet('generate','sign')][string] $Mode,[string[]] $InputLines = @())
    $classFile = Join-Path $script:InspectionCryptoClasses 'InspectionCrypto.class'
    if (!(Test-Path -LiteralPath $classFile) -or (Get-Item -LiteralPath $classFile).LastWriteTimeUtc -lt (Get-Item -LiteralPath $script:InspectionCryptoSource).LastWriteTimeUtc) {
        New-Item -ItemType Directory -Force $script:InspectionCryptoClasses | Out-Null
        & (Get-InspectionJava -Compiler) -encoding UTF-8 -d $script:InspectionCryptoClasses $script:InspectionCryptoSource
        if ($LASTEXITCODE -ne 0) { throw 'Failed to compile the inspection crypto helper.' }
    }
    $result = @($InputLines | & (Get-InspectionJava) -cp $script:InspectionCryptoClasses InspectionCrypto $Mode)
    if ($LASTEXITCODE -ne 0) { throw 'Inspection crypto operation failed.' }
    $result
}
function Invoke-InspectionAdmin {
    param([string[]]$Arguments,[string]$Jar)
    if (!$Jar) { $Jar = Join-Path $script:InspectionRoot 'target/mcpserver-inspection-v3.jar' }
    & (Get-InspectionJava) '-Dloader.main=com.szse.mcpserver.inspection.mock.InspectionAdmin' -cp $Jar org.springframework.boot.loader.launch.PropertiesLauncher @Arguments
    if ($LASTEXITCODE -ne 0) { throw 'Inspection offline administration failed; no real inspection was invoked.' }
}
