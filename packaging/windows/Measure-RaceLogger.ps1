[CmdletBinding()]
param(
    [ValidateSet('Baseline', 'Standard', 'Channels')]
    [string] $Mode = 'Baseline',
    [string] $ImagePath = $PSScriptRoot,
    [ValidateRange(1, 1800)]
    [int] $DurationSeconds = 300,
    [ValidateRange(1024, 65535)]
    [int] $Port = 8080,
    [string] $OutputRoot = (Join-Path ([Environment]::GetFolderPath('UserProfile')) 'RaceLogger\measurements'),
    [string] $GameBuild = '',
    [string] $Car = '',
    [string] $Track = '',
    [switch] $NoBrowser,
    [switch] $NoAutoRecording
)

# CPU uses accumulated process time divided by measured monotonic wall time.
# See Process.TotalProcessorTime, WorkingSet64 and PrivateMemorySize64 in Microsoft Learn.
function ConvertTo-MeasurementCsvCell($Value) {
    if ($null -eq $Value) { return '""' }
    $text = if ($Value -is [IFormattable]) {
        $Value.ToString($null, [Globalization.CultureInfo]::InvariantCulture)
    } else { [string] $Value }
    return '"' + $text.Replace('"', '""') + '"'
}

function Get-MeasurementCpu([double] $PreviousCpuSeconds, [double] $CurrentCpuSeconds,
                            [double] $WallSeconds, [int] $LogicalProcessors) {
    if ($WallSeconds -le 0 -or $LogicalProcessors -le 0 -or $CurrentCpuSeconds -lt $PreviousCpuSeconds) {
        return $null
    }
    $delta = $CurrentCpuSeconds - $PreviousCpuSeconds
    return [pscustomobject] @{
        OneCorePercent = 100.0 * $delta / $WallSeconds
        MachinePercent = 100.0 * $delta / ($WallSeconds * $LogicalProcessors)
        CpuSeconds = $delta
        WallSeconds = $WallSeconds
    }
}

function Get-MeasurementProperty($Object, [string] $Name) {
    if ($null -eq $Object) { return $null }
    $property = $Object.PSObject.Properties[$Name]
    if ($null -eq $property) { return $null }
    return $property.Value
}

function Assert-MeasurementIdentity($Identity, [int] $ExpectedProcessId, [bool] $ExpectedProbe, [bool] $ExpectedCompact) {
    $observedProcessId = Get-MeasurementProperty $Identity 'processId'
    $observedProbe = Get-MeasurementProperty $Identity 'probeEnabled'
    $observedCompact = Get-MeasurementProperty $Identity 'compactEnabled'
    if ($null -eq $observedProcessId -or [long] $observedProcessId -ne $ExpectedProcessId) {
        throw 'HTTP server PID does not match the application launched by this measurement.'
    }
    if ($null -eq $observedProbe -or $observedProbe -isnot [bool] -or $observedProbe -ne $ExpectedProbe) {
        throw 'The server did not apply the requested raw probe setting.'
    }
    if ($observedCompact -isnot [bool] -or $observedCompact -ne $ExpectedCompact) {
        throw 'The server did not apply the requested standard recording setting.'
    }
}

function Assert-MeasurementChildEvidence($Candidate, [int] $ExpectedProcessId,
                                         [int] $LauncherProcessId, [string] $ExpectedExecutable,
                                         [DateTime] $LauncherStartedUtc) {
    if ($null -eq $Candidate -or [long] (Get-MeasurementProperty $Candidate 'ProcessId') -ne $ExpectedProcessId -or
        [long] (Get-MeasurementProperty $Candidate 'ParentProcessId') -ne $LauncherProcessId) {
        throw 'HTTP server process is not a direct child of the launched application.'
    }
    $path = Get-MeasurementProperty $Candidate 'ExecutablePath'
    $created = Get-MeasurementProperty $Candidate 'CreationDate'
    if ([string]::IsNullOrWhiteSpace($path) -or $null -eq $created -or
        ![string]::Equals([IO.Path]::GetFullPath($path), [IO.Path]::GetFullPath($ExpectedExecutable),
                         [StringComparison]::OrdinalIgnoreCase) -or
        ([DateTime] $created).ToUniversalTime() -lt $LauncherStartedUtc.ToUniversalTime()) {
        throw 'The child process executable or creation time does not match this launch.'
    }
}

function Resolve-MeasurementProcess($Identity, [Diagnostics.Process] $Launcher, [string] $Executable) {
    $observed = Get-MeasurementProperty $Identity 'processId'
    if ($null -eq $observed -or [long] $observed -le 0 -or [long] $observed -gt [int]::MaxValue) {
        throw 'HTTP server returned an invalid process identity.'
    }
    if ($Launcher.HasExited) { throw 'The original launcher exited before its server identity was verified.' }
    $runtimeId = [int] $observed
    if ($runtimeId -eq $Launcher.Id) { return $Launcher }

    # The Windows jpackage launcher may relaunch its executable as a JVM child and wait for it.
    # Prove direct ownership from the OS; a matching name or HTTP-reported PID alone is insufficient.
    $candidate = Get-CimInstance -ClassName Win32_Process -Filter "ProcessId = $runtimeId" -ErrorAction Stop
    Assert-MeasurementChildEvidence $candidate $runtimeId $Launcher.Id $Executable ($Launcher.StartTime.ToUniversalTime())
    $runtime = [Diagnostics.Process]::GetProcessById($runtimeId)
    try {
        $runtime.Handle | Out-Null
        $runtime.Refresh()
        if ($runtime.HasExited -or
            [Math]::Abs(($runtime.StartTime.ToUniversalTime() - ([DateTime] $candidate.CreationDate).ToUniversalTime()).TotalMilliseconds) -gt 1) {
            throw 'The child process changed while its ownership was being verified.'
        }
        return $runtime
    } catch { $runtime.Dispose(); throw }
}

# Dot-sourcing loads pure helpers for the test script without starting an application.
if ($MyInvocation.InvocationName -eq '.') { return }

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
if ([Environment]::OSVersion.Platform -ne [PlatformID]::Win32NT) {
    throw 'The packaged-application measurement requires Windows.'
}
Add-Type -AssemblyName System.Net.Http

$imageRoot = (Resolve-Path -LiteralPath $ImagePath).Path
$mainExe = Join-Path $imageRoot 'RaceLogger.exe'
if (!(Test-Path -LiteralPath $mainExe -PathType Leaf)) { throw "RaceLogger.exe not found in $imageRoot" }

# Binding refuses any existing listener; readiness is also checked by PID to cover a startup race.
$portCheck = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, $Port)
try { $portCheck.Start() } catch { throw "Port $Port is occupied. Exit the existing application before measuring." }
finally { $portCheck.Stop() }

$runName = '{0}-{1}-{2}' -f (Get-Date -Format 'yyyy-MM-dd_HHmmssfff'), $Mode.ToLowerInvariant(),
                             ([guid]::NewGuid().ToString('N').Substring(0, 8))
$runDirectory = [IO.Path]::GetFullPath((Join-Path $OutputRoot $runName))
[IO.Directory]::CreateDirectory($runDirectory) | Out-Null
$recordingDirectory = Join-Path $runDirectory 'recordings'
[IO.Directory]::CreateDirectory($recordingDirectory) | Out-Null
$metricsPath = Join-Path $runDirectory 'process-metrics.csv'
$summaryPath = Join-Path $runDirectory 'measurement.json'
$logPath = Join-Path $runDirectory 'application.log'
$baseUri = "http://127.0.0.1:$Port"
$probeEnabled = $Mode -eq 'Channels'
$compactEnabled = $Mode -eq 'Standard'
$logicalProcessors = [Environment]::ProcessorCount
$utf8 = [Text.UTF8Encoding]::new($false)
$handler = [Net.Http.HttpClientHandler]::new()
$handler.UseProxy = $false
$http = [Net.Http.HttpClient]::new($handler)
$http.Timeout = [TimeSpan]::FromSeconds(2)
$http.DefaultRequestHeaders.Add('X-Race-Logger', '1')

function Invoke-MeasurementApi([string] $Path, [string] $Method = 'GET', $Body = $null) {
    $request = [Net.Http.HttpRequestMessage]::new([Net.Http.HttpMethod]::new($Method), "$baseUri$Path")
    $response = $null
    try {
        if ($null -ne $Body) {
            $request.Content = [Net.Http.StringContent]::new(($Body | ConvertTo-Json -Compress), $utf8, 'application/json')
        }
        $response = $http.SendAsync($request).GetAwaiter().GetResult()
        $response.EnsureSuccessStatusCode() | Out-Null
        $text = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        if (![string]::IsNullOrWhiteSpace($text)) { return ($text | ConvertFrom-Json) }
        return $null
    } finally {
        if ($null -ne $response) { $response.Dispose() }
        $request.Dispose()
    }
}

$packageJars = @(Get-ChildItem -LiteralPath (Join-Path $imageRoot 'app') -Filter '*.jar' -File |
    ForEach-Object { [pscustomobject] @{ name = $_.Name; sha256 = (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash } })
$loggerProcess = $null
$launcherProcess = $null
$writer = $null
$metricsStream = $null
$cleanupErrors = [Collections.Generic.List[string]]::new()
$identityVerified = $false
$identity = $null
$shutdownRequested = $false
$shutdownCompleted = $false
$failure = $null
$stopReason = 'interrupted'
$startedUtc = [DateTime]::UtcNow
$sampleCount = 0
$apiFailures = 0
$sampledPeakWorkingSet = [long] 0
$sampledPeakPrivateBytes = [long] 0
$cpuSecondsTotal = 0.0
$wallSecondsTotal = 0.0
$lastStatus = $null
$measurementClock = [Diagnostics.Stopwatch]::new()
$processExitCode = $null
$processIdForSummary = $null
$launcherIdForSummary = $null
$launcherExitCode = $null

try {
    $arguments = @(
        "--server.port=$Port",
        '--race-logger.auto-record.simulator=rally',
        "--race-logger.channels.enabled=$($compactEnabled.ToString().ToLowerInvariant())",
        "--race-logger.probe.enabled=$($probeEnabled.ToString().ToLowerInvariant())",
        "--race-logger.probe.max-seconds=$([Math]::Max(10, $DurationSeconds))",
        '--race-logger.probe.interval-millis=20',
        '--race-logger.auto-record.enabled=false',
        "--race-logger.open-browser=$((!$NoBrowser).ToString().ToLowerInvariant())",
        ('"--race-logger.recording-directory={0}"' -f $recordingDirectory),
        ('"--logging.file.name={0}"' -f $logPath)
    )
    # Pass the user-supplied label as data, including spaces and quotes on Windows.
    $oldBuild = [Environment]::GetEnvironmentVariable('RACELOGGER_CHANNELS_GAMEBUILD')
    try {
        if ($GameBuild) { [Environment]::SetEnvironmentVariable('RACELOGGER_CHANNELS_GAMEBUILD', $GameBuild) }
        $launcherProcess = Start-Process -FilePath $mainExe -ArgumentList $arguments -PassThru
    } finally { [Environment]::SetEnvironmentVariable('RACELOGGER_CHANNELS_GAMEBUILD', $oldBuild) }
    $loggerProcess = $launcherProcess
    $launcherIdForSummary = $launcherProcess.Id
    $processIdForSummary = $loggerProcess.Id
    $startupClock = [Diagnostics.Stopwatch]::StartNew()
    $identity = $null
    while ($startupClock.Elapsed.TotalSeconds -lt 45) {
        if ($loggerProcess.HasExited) { throw 'Application exited before becoming ready. Inspect application.log.' }
        try { $identity = Invoke-MeasurementApi '/api/measurement' } catch {
            Start-Sleep -Milliseconds 200
            continue
        }
        $resolvedProcess = Resolve-MeasurementProcess $identity $launcherProcess $mainExe
        try { Assert-MeasurementIdentity $identity $resolvedProcess.Id $probeEnabled $compactEnabled } catch {
            if (![object]::ReferenceEquals($resolvedProcess, $launcherProcess)) { $resolvedProcess.Dispose() }
            throw
        }
        $loggerProcess = $resolvedProcess
        $processIdForSummary = $loggerProcess.Id
        $identityVerified = $true
        break
    }
    if (!$identityVerified) { throw 'The measurement identity endpoint did not become ready within 45 seconds.' }
    if (![string]::IsNullOrWhiteSpace($Car) -or ![string]::IsNullOrWhiteSpace($Track)) {
        Invoke-MeasurementApi '/api/recording/labels' 'POST' @{ car = $Car; track = $Track } | Out-Null
    }
    if (!$NoAutoRecording) { Invoke-MeasurementApi '/api/recording/auto/true' 'POST' | Out-Null }

    $metricsStream = [IO.File]::Open($metricsPath, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::Read)
    $writer = [IO.StreamWriter]::new($metricsStream, $utf8)
    $writer.AutoFlush = $true
    $columns = @('timestamp_utc', 'elapsed_s', 'process_id', 'cpu_one_core_percent', 'cpu_machine_percent',
                 'working_set_bytes', 'private_bytes', 'previous_recording_state', 'recording_state', 'recording_id',
                 'written_samples', 'captured_samples', 'recording_elapsed_s', 'source_gaps', 'discontinuities',
                 'unstable_reads', 'queue_drops', 'queue_high_water', 'sample_interval_p99_ns', 'read_p99_ns',
                 'write_p99_ns', 'status_request_ok')
    $writer.WriteLine(($columns -join ','))
    $loggerProcess.Refresh()
    $previousCpu = $loggerProcess.TotalProcessorTime.TotalSeconds
    $previousWall = 0.0
    $previousState = $null
    $measurementClock.Start()
    Write-Host "Profile: $Mode. Application PID: $($loggerProcess.Id). Measurement duration: $DurationSeconds seconds."
    Write-Host "Output: $runDirectory"
    Write-Host 'Start the control run in Rally. Closing the dashboard exits the app normally; Ctrl+C also requests a graceful exit.'
    $nextSampleAt = 1.0

    while ($measurementClock.Elapsed.TotalSeconds -lt $DurationSeconds) {
        $remaining = $nextSampleAt - $measurementClock.Elapsed.TotalSeconds
        if ($remaining -gt 0) { Start-Sleep -Milliseconds ([int] [Math]::Min(250, [Math]::Ceiling($remaining * 1000))) ; continue }
        $loggerProcess.Refresh()
        if ($loggerProcess.HasExited) { $stopReason = 'application_exit'; break }
        try {
            $currentCpu = $loggerProcess.TotalProcessorTime.TotalSeconds
            $workingSet = $loggerProcess.WorkingSet64
            $privateBytes = $loggerProcess.PrivateMemorySize64
        } catch {
            if ($loggerProcess.HasExited) { $stopReason = 'application_exit'; break }
            throw
        }
        $wall = $measurementClock.Elapsed.TotalSeconds
        $sampleUtc = [DateTime]::UtcNow.ToString('O')
        $cpu = Get-MeasurementCpu $previousCpu $currentCpu ($wall - $previousWall) $logicalProcessors
        $previousCpu = $currentCpu
        $previousWall = $wall
        $statusOk = $true
        $status = $null
        try { $status = Invoke-MeasurementApi '/api/status'; $lastStatus = $status } catch { $apiFailures++; $statusOk = $false }
        $recording = Get-MeasurementProperty $status 'recording'
        $diagnostics = Get-MeasurementProperty $recording 'diagnostics'
        $recordingState = Get-MeasurementProperty $recording 'state'
        $sampleInterval = Get-MeasurementProperty $diagnostics 'sampleIntervalTiming'
        $readTiming = Get-MeasurementProperty $diagnostics 'readTiming'
        $writeTiming = Get-MeasurementProperty $diagnostics 'writeTiming'
        $oneCorePercent = $null
        $machinePercent = $null
        if ($null -ne $cpu) {
            $oneCorePercent = $cpu.OneCorePercent
            $machinePercent = $cpu.MachinePercent
            $cpuSecondsTotal += $cpu.CpuSeconds
            $wallSecondsTotal += $cpu.WallSeconds
        }
        $values = @(
            $sampleUtc, $wall, $loggerProcess.Id, $oneCorePercent, $machinePercent,
            $workingSet, $privateBytes, $previousState, $recordingState,
            (Get-MeasurementProperty $recording 'recordingId'),
            (Get-MeasurementProperty $recording 'samples'),
            (Get-MeasurementProperty $diagnostics 'capturedSamples'),
            (Get-MeasurementProperty $recording 'elapsedSeconds'),
            (Get-MeasurementProperty $recording 'estimatedGaps'),
            (Get-MeasurementProperty $recording 'discontinuities'),
            (Get-MeasurementProperty $recording 'unstableReads'),
            (Get-MeasurementProperty $diagnostics 'queueDrops'),
            (Get-MeasurementProperty $diagnostics 'queueHighWater'),
            (Get-MeasurementProperty $sampleInterval 'p99Nanos'),
            (Get-MeasurementProperty $readTiming 'p99Nanos'),
            (Get-MeasurementProperty $writeTiming 'p99Nanos'), $statusOk
        )
        $writer.WriteLine((($values | ForEach-Object { ConvertTo-MeasurementCsvCell $_ }) -join ','))
        $sampleCount++
        $sampledPeakWorkingSet = [Math]::Max($sampledPeakWorkingSet, $workingSet)
        $sampledPeakPrivateBytes = [Math]::Max($sampledPeakPrivateBytes, $privateBytes)
        $previousState = $recordingState
        # Do not burst a backlog of samples after a slow HTTP response or computer sleep.
        $nextSampleAt = [Math]::Max($nextSampleAt + 1.0, $measurementClock.Elapsed.TotalSeconds + 0.05)
    }
    if ($stopReason -eq 'interrupted') { $stopReason = 'duration_elapsed' }
} catch {
    $failure = $_
    $stopReason = 'error'
    Write-Warning ("Measurement failed: " + $failure.Exception.Message)
} finally {
    $measurementClock.Stop()
    try { if ($null -ne $writer) { $writer.Dispose() } } catch {
        $cleanupErrors.Add('metrics writer: ' + $_.Exception.Message)
        Write-Warning $cleanupErrors[$cleanupErrors.Count - 1]
    }
    try { if ($null -ne $metricsStream) { $metricsStream.Dispose() } } catch {
        $cleanupErrors.Add('metrics stream: ' + $_.Exception.Message)
        Write-Warning $cleanupErrors[$cleanupErrors.Count - 1]
    }
    if ($null -ne $loggerProcess) {
        try {
            $loggerProcess.Refresh()
            if (!$loggerProcess.HasExited -and $identityVerified) {
                try {
                    # Revalidate ownership before sending a mutation to the local port.
                    $identity = Invoke-MeasurementApi '/api/measurement'
                    Assert-MeasurementIdentity $identity $loggerProcess.Id $probeEnabled $compactEnabled
                    Invoke-MeasurementApi '/api/application/shutdown' 'POST' | Out-Null
                    $shutdownRequested = $true
                } catch {
                    $cleanupErrors.Add('shutdown request: ' + $_.Exception.Message)
                    Write-Warning 'Could not request application shutdown. Close its dashboard or use Exit application.'
                }
            }
            if (!$loggerProcess.HasExited -and $shutdownRequested) {
                if (!$loggerProcess.WaitForExit(45000)) {
                    $cleanupErrors.Add('Application did not finish within 45 seconds; it was not killed.')
                    Write-Warning 'The application is still finishing its files. It was not killed; let it finish or inspect its log.'
                }
            }
            $shutdownCompleted = $loggerProcess.HasExited
            if ($shutdownCompleted) { $processExitCode = $loggerProcess.ExitCode }
        } catch {
            $cleanupErrors.Add('application completion: ' + $_.Exception.Message)
            Write-Warning $cleanupErrors[$cleanupErrors.Count - 1]
        }
    }
    if ($null -ne $launcherProcess) {
        try {
            if ($shutdownCompleted -and !$launcherProcess.HasExited) { $launcherProcess.WaitForExit(5000) | Out-Null }
            if ($launcherProcess.HasExited) { $launcherExitCode = $launcherProcess.ExitCode }
            else {
                $shutdownCompleted = $false
                if ($identityVerified) { $cleanupErrors.Add('The launch-parent process has not exited.') }
            }
        } catch {
            $cleanupErrors.Add('launcher completion: ' + $_.Exception.Message)
            Write-Warning $cleanupErrors[$cleanupErrors.Count - 1]
        }
    }
    # Release handles even if metric flush, HTTP shutdown or the summary write fails.
    try { $http.Dispose() } catch { $cleanupErrors.Add('HTTP disposal: ' + $_.Exception.Message) }
    try { if ($null -ne $loggerProcess) { $loggerProcess.Dispose() } } catch {
        $cleanupErrors.Add('JVM process handle: ' + $_.Exception.Message)
    }
    try {
        if ($null -ne $launcherProcess -and ![object]::ReferenceEquals($loggerProcess, $launcherProcess)) { $launcherProcess.Dispose() }
    } catch { $cleanupErrors.Add('launcher process handle: ' + $_.Exception.Message) }
    if ($cleanupErrors.Count -gt 0) { $stopReason = 'error' }

    $meanCpu = Get-MeasurementCpu 0 $cpuSecondsTotal $wallSecondsTotal $logicalProcessors
    $summary = [ordered] @{
        schemaVersion = 1
        mode = $Mode
        probeEnabled = $probeEnabled
        compactEnabled = $compactEnabled
        channelSettings = (Get-MeasurementProperty $identity 'channelSettings')
        probeSettings = (Get-MeasurementProperty $identity 'settings')
        startedUtc = $startedUtc.ToString('O')
        finishedUtc = [DateTime]::UtcNow.ToString('O')
        measuredSeconds = $measurementClock.Elapsed.TotalSeconds
        requestedSeconds = $DurationSeconds
        stopReason = $stopReason
        processId = $processIdForSummary
        launcherProcessId = $launcherIdForSummary
        launcherExitCode = $launcherExitCode
        identityVerified = $identityVerified
        logicalProcessorsForNormalization = $logicalProcessors
        cpuScope = 'Verified RaceLogger JVM process only; waiting launcher, browser and game excluded'
        cpuOneCoreDefinition = '100 * process CPU seconds / monotonic wall seconds; may exceed 100'
        cpuMachineDefinition = 'cpuOneCorePercent / logicalProcessorsForNormalization'
        meanCpuOneCorePercent = $(if ($null -ne $meanCpu) { $meanCpu.OneCorePercent } else { $null })
        meanCpuMachinePercent = $(if ($null -ne $meanCpu) { $meanCpu.MachinePercent } else { $null })
        sampledPeakWorkingSetBytes = $sampledPeakWorkingSet
        sampledPeakPrivateBytes = $sampledPeakPrivateBytes
        sampleCount = $sampleCount
        statusRequestFailures = $apiFailures
        game = 'Assetto Corsa Rally'
        gameBuildUserLabel = $GameBuild
        carUserLabel = $Car
        trackUserLabel = $Track
        powershellVersion = $PSVersionTable.PSVersion.ToString()
        osVersion = [Environment]::OSVersion.VersionString
        packageJars = $packageJars
        shutdownRequested = $shutdownRequested
        shutdownCompleted = $shutdownCompleted
        processExitCode = $processExitCode
        error = $(if ($null -ne $failure) { $failure.Exception.Message } else { $null })
        cleanupErrors = $cleanupErrors.ToArray()
        lastObservedStatus = $lastStatus
    }
    try {
        $summary.recordingCsvFiles = @(Get-ChildItem -LiteralPath $recordingDirectory -File -Filter '*.csv' |
            Select-Object Name, Length)
        [IO.File]::WriteAllText($summaryPath, ($summary | ConvertTo-Json -Depth 15), $utf8)
        Write-Host "Measurement saved: $runDirectory"
    } catch {
        $cleanupErrors.Add('summary write: ' + $_.Exception.Message)
        Write-Warning ("Could not save measurement.json in " + $runDirectory + ': ' + $_.Exception.Message)
    }
}
if ($null -ne $failure) { throw $failure }
if ($cleanupErrors.Count -gt 0) { throw ('Measurement cleanup failed: ' + ($cleanupErrors -join '; ')) }
