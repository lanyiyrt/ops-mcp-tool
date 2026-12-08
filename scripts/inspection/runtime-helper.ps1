# Windows PowerShell 5.1 / 7 runtime and properties helpers. No identity signing dependency.
$script:InspectionRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
function Get-InspectionJava {
    param([switch] $Compiler)
    $binary = if ($Compiler) { 'javac' } else { 'java' }
    $candidates = @()
    if ($env:JAVA_HOME) { $candidates += (Join-Path $env:JAVA_HOME "bin/$binary.exe") }
    $candidates += @("C:/Program Files/Java/latest/jdk-21/bin/$binary.exe","D:/Program Files/Java/jdk-21/bin/$binary.exe")
    foreach ($candidate in $candidates) { if (Test-Path -LiteralPath $candidate) { return (Resolve-Path -LiteralPath $candidate).Path } }
    $command = Get-Command $binary -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }
    throw 'JDK 21 is required. Set JAVA_HOME to a JDK 21 installation.'
}
function Read-InspectionProperties([string] $Path) {
    $result = @{}
    foreach ($line in [IO.File]::ReadAllLines((Resolve-Path -LiteralPath $Path).Path)) {
        if ($line -match '^\s*([^#!\s][^=]*)=(.*)$') { $result[$Matches[1].Trim()] = $Matches[2] }
    }
    $result
}
function Write-InspectionProperties([string] $Path,[string[]] $Lines) {
    $builder = [Text.StringBuilder]::new()
    foreach ($line in $Lines) {
        foreach ($ch in $line.ToCharArray()) {
            if ([int]$ch -gt 127) { [void]$builder.Append(('\u{0:x4}' -f [int]$ch)) } else { [void]$builder.Append($ch) }
        }
        [void]$builder.AppendLine()
    }
    [IO.File]::WriteAllText($Path,$builder.ToString(),[Text.UTF8Encoding]::new($false))
}
