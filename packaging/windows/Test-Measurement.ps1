param([string] $ImagePath = 'dist/RaceLogger', [switch] $UnitOnly)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$scriptPath = Join-Path $PSScriptRoot 'Measure-RaceLogger.ps1'
. $scriptPath -ImagePath $ImagePath

function Assert-Equal($Actual, $Expected, [string] $Message) {
    if ($Actual -ne $Expected) { throw "$Message : actual=[$Actual], expected=[$Expected]" }
}
function Assert-Throws([scriptblock] $Action, [string] $Message) {
    $caught = $false
    try { & $Action } catch { $caught = $true }
    if (!$caught) { throw $Message }
}

Assert-Equal (ConvertTo-MeasurementCsvCell $null) '""' 'CSV empty field'
Assert-Equal (ConvertTo-MeasurementCsvCell 'a,"b"') '"a,""b"""' 'CSV quotes'
$originalCulture = [Threading.Thread]::CurrentThread.CurrentCulture
try {
    [Threading.Thread]::CurrentThread.CurrentCulture = [Globalization.CultureInfo]::GetCultureInfo('de-DE')
    Assert-Equal (ConvertTo-MeasurementCsvCell 1.25) '"1.25"' 'CSV numeric locale'
} finally { [Threading.Thread]::CurrentThread.CurrentCulture = $originalCulture }

$cpu = Get-MeasurementCpu 12 14 2 4
Assert-Equal $cpu.OneCorePercent 100 'One-core CPU normalization'
Assert-Equal $cpu.MachinePercent 25 'Whole-machine CPU normalization'
Assert-Equal (Get-MeasurementCpu 0 2 1 1).OneCorePercent 200 'Multithread CPU may exceed one core'
Assert-Equal (Get-MeasurementCpu 2 1 1 4) $null 'Counter reset is unavailable, not zero'
Assert-Equal (Get-MeasurementCpu 1 2 0 4) $null 'Zero wall interval'
Assert-Equal (Get-MeasurementCpu 1 2 1 0) $null 'Unknown processor count'
Assert-MeasurementIdentity ([pscustomobject] @{ processId = 123; probeEnabled = $false }) 123 $false
Assert-Throws { Assert-MeasurementIdentity ([pscustomobject] @{ processId = 124; probeEnabled = $false }) 123 $false } 'Wrong PID was accepted'
Assert-Throws { Assert-MeasurementIdentity ([pscustomobject] @{ processId = 123; probeEnabled = $true }) 123 $false } 'Wrong mode was accepted'
Assert-Throws { Assert-MeasurementIdentity ([pscustomobject] @{ processId = 123; probeEnabled = 'false' }) 123 $false } 'String mode was accepted'
Assert-Throws { Assert-MeasurementIdentity ([pscustomobject] @{}) 123 $false } 'Missing identity was accepted'
Write-Output 'Measurement helper checks passed.'
if ($UnitOnly) { return }

if ([Environment]::OSVersion.Platform -ne [PlatformID]::Win32NT) { throw 'Packaged measurement smoke test requires Windows.' }
$imageRoot = (Resolve-Path -LiteralPath $ImagePath).Path
$smokeRoot = Join-Path ([IO.Path]::GetTempPath()) ('Race Logger measurement ' + [guid]::NewGuid().ToString('N'))
[IO.Directory]::CreateDirectory($smokeRoot) | Out-Null
try {
    foreach ($profile in @('Baseline', 'Channels')) {
        $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
        try { $listener.Start(); $freePort = $listener.LocalEndpoint.Port } finally { $listener.Stop() }
        & $scriptPath -Mode $profile -ImagePath $imageRoot -DurationSeconds 4 -Port $freePort -OutputRoot $smokeRoot -NoBrowser -NoAutoRecording
        $resultDirectory = Get-ChildItem -LiteralPath $smokeRoot -Directory |
            Where-Object { $_.Name -like "*-$($profile.ToLowerInvariant())-*" } | Select-Object -First 1
        if ($null -eq $resultDirectory) { throw "No measurement folder for $profile" }
        $summary = Get-Content -LiteralPath (Join-Path $resultDirectory.FullName 'measurement.json') -Raw | ConvertFrom-Json
        $rows = @(Import-Csv -LiteralPath (Join-Path $resultDirectory.FullName 'process-metrics.csv'))
        Assert-Equal $summary.mode $profile 'Summary profile'
        Assert-Equal $summary.identityVerified $true 'Endpoint process identity'
        Assert-Equal $summary.probeEnabled ($profile -eq 'Channels') 'Configured probe profile'
        Assert-Equal $summary.shutdownCompleted $true 'Graceful harness shutdown'
        Assert-Equal $summary.processExitCode 0 'Application exit code'
        if ($rows.Count -lt 1 -or $summary.sampleCount -ne $rows.Count) { throw 'Missing or inconsistent process samples' }
        if ($summary.statusRequestFailures -ne 0) { throw 'Status polling failed in package smoke test' }
        if ($summary.sampledPeakWorkingSetBytes -le 0 -or $summary.sampledPeakPrivateBytes -le 0) { throw 'No memory measurements' }
        if (@($summary.packageJars).Count -lt 1) { throw 'Missing package hashes' }
        foreach ($row in $rows) {
            if (@($row.PSObject.Properties).Count -ne 22) { throw 'CSV column count changed or missing values shifted columns' }
            Assert-Equal $row.process_id ([string] $summary.processId) 'Process sample PID'
            Assert-Equal $row.status_request_ok 'True' 'Successful status request'
            [double]::Parse($row.cpu_machine_percent, [Globalization.CultureInfo]::InvariantCulture) | Out-Null
        }
    }
    $occupied = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
    try {
        $occupied.Start()
        $occupiedPort = $occupied.LocalEndpoint.Port
        Assert-Throws { & $scriptPath -Mode Baseline -ImagePath $imageRoot -DurationSeconds 4 -Port $occupiedPort -OutputRoot $smokeRoot -NoBrowser -NoAutoRecording } 'Occupied port must not attach to an existing server'
    } finally { $occupied.Stop() }
    Write-Output 'Windows measurement smoke passed: both profiles, process identity, streamed CSV, package hashes, graceful exit, occupied-port refusal. No real game integration was exercised.'
} finally { Remove-Item -LiteralPath $smokeRoot -Recurse -Force }
