[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Upstream,
    [Parameter(Mandatory)][string]$Classes,
    [Parameter(Mandatory)][string]$NativeAdapter,
    [Parameter(Mandatory)][string]$NativeReceipt,
    [Parameter(Mandatory)][string]$Bundle,
    [Parameter(Mandatory)][string]$Report,
    [ValidateSet('baseline', 'faf2c24c')][string]$Reference = 'faf2c24c',
    [string]$Python = 'python',
    [string]$Java = 'java'
)

$ErrorActionPreference = 'Stop'
if ([Environment]::OSVersion.Platform -ne [PlatformID]::Win32NT) {
    throw 'Use native Windows for the Windows parity inventory.'
}

$gate = Join-Path $PSScriptRoot 'windows_parity_gate.py'
$arguments = @(
    $gate, '--reference', $Reference, '--upstream', $Upstream,
    '--classes', $Classes, '--java', $Java, '--native-adapter', $NativeAdapter,
    '--native-receipt', $NativeReceipt, '--vanilla-bundle', $Bundle, '--report', $Report
)
& $Python @arguments
exit $LASTEXITCODE
