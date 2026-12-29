param([string] $ImagePath = 'dist/RaceLogger')

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$imageRoot = (Resolve-Path -LiteralPath $ImagePath).Path

function Assert-Subsystem([string] $Executable, [int] $Expected) {
    $bytes = [System.IO.File]::ReadAllBytes($Executable)
    if ($bytes.Length -lt 64 -or [BitConverter]::ToUInt16($bytes, 0) -ne 0x5A4D) {
        throw "Not a Windows executable: $Executable"
    }
    # PE header location is at DOS offset 0x3c; Subsystem is optional-header offset 68.
    # https://learn.microsoft.com/en-us/windows/win32/debug/pe-format
    $pe = [BitConverter]::ToInt32($bytes, 0x3c)
    if ($pe -lt 0 -or $pe + 94 -gt $bytes.Length -or [BitConverter]::ToUInt32($bytes, $pe) -ne 0x4550) {
        throw "Invalid PE header: $Executable"
    }
    $subsystem = [BitConverter]::ToUInt16($bytes, $pe + 24 + 68)
    if ($subsystem -ne $Expected) {
        throw "$Executable has PE subsystem $subsystem; expected $Expected"
    }
}

$mainExe = Join-Path $imageRoot 'RaceLogger.exe'
Assert-Subsystem $mainExe 2 # WINDOWS_GUI: no console allocation on double-click.
Assert-Subsystem (Join-Path $imageRoot 'RaceLoggerDebug.exe') 3 # WINDOWS_CUI: explicit debug console.
if (@(Get-ChildItem -LiteralPath $imageRoot -Filter '*.exe' -File).Count -ne 2) {
    throw 'Expected the automatic desktop launcher and its debug variant'
}

foreach ($launcher in @('RaceLogger', 'RaceLoggerDebug')) {
    $config = Get-Content -LiteralPath (Join-Path $imageRoot "app/$launcher.cfg") -Raw
    foreach ($option in @('--enable-native-access=ALL-UNNAMED', '-Drace-logger.open-browser=true',
                           '-Drace-logger.desktop.enabled=true')) {
        if (!$config.Contains("java-options=$option")) { throw "$launcher is missing $option" }
    }
    $debugEnabled = $config.Contains('java-options=-Drace-logger.debug-controls=true')
    if ($debugEnabled -ne ($launcher -eq 'RaceLoggerDebug')) {
        throw "Unexpected debug controls configuration in $launcher"
    }
}

# Exercise the shipped GUI executable and bundled runtime, including argument/log paths with spaces.
# No game or real browser is launched. Native WebSockets represent connected dashboard pages.
$smokeDirectory = Join-Path ([System.IO.Path]::GetTempPath()) ("Race Logger smoke " + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $smokeDirectory | Out-Null

# Synthetic Rally save. Keep the fixture and all child processes away from the user's actual save.
$smokeLocalData = Join-Path $smokeDirectory 'AppData/Local'
function New-RallySettingsFixture {
    function Write-FixtureString([IO.BinaryWriter] $Writer, [string] $Value) {
        $Writer.Write([int]($Value.Length + 1))
        $Writer.Write([Text.Encoding]::ASCII.GetBytes($Value))
        $Writer.Write([byte]0)
    }
    $folder = Join-Path $smokeLocalData 'acr/Saved/SaveGames'
    [IO.Directory]::CreateDirectory($folder) | Out-Null
    $path = Join-Path $folder 'PlayerDataSaveSlot.sav'
    $writer = [IO.BinaryWriter]::new([IO.File]::Open($path, [IO.FileMode]::CreateNew))
    try {
        $writer.Write([Text.Encoding]::ASCII.GetBytes('GVAS'))
        $writer.Write([byte[]]::new(64))
        Write-FixtureString $writer 'PlayerSaveGameData'
        $sizeOffset = $writer.BaseStream.Position
        $writer.Write([int]0)
        Write-FixtureString $writer 'en'
        $writer.Write([byte[]]::new(40))
        Write-FixtureString $writer 'CoDriver'
        Write-FixtureString $writer 'Normal'
        $writer.Write([int]1)
        $writer.Write([single]540) # Half of the configured 1080-degree range.
        $writer.Write([single]1)
        $writer.Write([int]1)
        $writer.Write([byte[]]::new(108))
        $payloadSize = $writer.BaseStream.Position - $sizeOffset - 4
        $writer.BaseStream.Position = $sizeOffset
        $writer.Write([int]$payloadSize)
    } finally { $writer.Dispose() }
}

function Start-Desktop([string] $LogPath, [string[]] $ExtraArguments) {
    $arguments = @('--race-logger.open-browser=false',
                   ('"--logging.file.name={0}"' -f $LogPath)) + $ExtraArguments
    # Inject LOCALAPPDATA in the child's environment only. The invoking shell is unchanged.
    $start = [Diagnostics.ProcessStartInfo]::new($mainExe, ($arguments -join ' '))
    $start.UseShellExecute = $false
    $start.Environment['LOCALAPPDATA'] = $smokeLocalData
    return [Diagnostics.Process]::Start($start)
}

function Assert-CleanExit([System.Diagnostics.Process] $Process, [string] $LogPath, [int] $TimeoutMillis) {
    if (!$Process.WaitForExit($TimeoutMillis)) { throw 'Packaged desktop did not shut down' }
    if ($Process.ExitCode -ne 0) { throw "Packaged desktop exited with code $($Process.ExitCode)" }
    $log = Get-Content -LiteralPath $LogPath -Raw
    if (!$log.Contains('Started RaceLoggerApplication') -or !$log.Contains('Graceful shutdown complete')) {
        throw 'Packaged desktop did not complete server startup and graceful shutdown'
    }
}

function Wait-DesktopReady([System.Diagnostics.Process] $Process, [string] $BaseUrl) {
    $deadline = [DateTime]::UtcNow.AddSeconds(30)
    while ([DateTime]::UtcNow -lt $deadline) {
        if ($Process.HasExited) { throw 'Packaged desktop exited before becoming ready' }
        try {
            $response = Invoke-WebRequest -Uri "$BaseUrl/api/status" -NoProxy -TimeoutSec 1
            if ($response.StatusCode -eq 200) { return }
        } catch { Start-Sleep -Milliseconds 100 }
    }
    throw 'Packaged desktop did not serve its HTTP API'
}

function Close-Page([System.Net.WebSockets.ClientWebSocket] $Page) {
    $timeout = [System.Threading.CancellationTokenSource]::new(5000)
    try {
        $Page.CloseAsync([System.Net.WebSockets.WebSocketCloseStatus]::NormalClosure,
                        'smoke tab closed', $timeout.Token).GetAwaiter().GetResult()
    } finally { $timeout.Dispose() }
}

# Exercise the ordinary EXE against short-lived synthetic pages. CreateNew refuses an existing game mapping.
function Test-StandardRecording([string] $BaseUrl, [string] $OutputDirectory, $RallyPhysics, $EvoPhysics, $EvoGraphics) {
    $owned = [System.Collections.Generic.List[System.IDisposable]]::new()
    try {
        $graphics = [IO.MemoryMappedFiles.MemoryMappedFile]::CreateNew('Local\acpmf_graphics', 1588)
        $owned.Add($graphics)
        $p = $RallyPhysics
        $g = $graphics.CreateViewAccessor()
        $owned.Add($g)
        $p.Write(20, [int]3200)
        $p.Write(28, [single]72)
        $p.Write(40, [single]20)
        $p.Write(576, [single]20)
        for ($wheel = 0; $wheel -lt 4; $wheel++) {
            $p.Write(88 + 4 * $wheel, [single](28 + $wheel))
            $p.Write(104 + 4 * $wheel, [single]60)
            $p.Write(152 + 4 * $wheel, [single](300 + $wheel))
        }
        $clock = [Diagnostics.Stopwatch]::StartNew()
        for ($packet = 1; $clock.Elapsed.TotalSeconds -lt 5; $packet++) {
            # Calibrate while coasting, then apply the brake and slow only wheel 0.
            $braking = $clock.Elapsed.TotalSeconds -ge 3 -and $clock.Elapsed.TotalSeconds -lt 4
            $p.Write(8, [single]$(if ($braking) { 0.8 } else { 0 }))
            $p.Write(104, [single]$(if ($braking) { 10 } else { 60 }))
            $g.Write(264, [single](50 + 20 * $clock.Elapsed.TotalSeconds))
            $g.Write(0, [int]$packet)
            $p.Write(0, [int]$packet)
            $EvoGraphics.Write(0, [int]$packet)
            $EvoPhysics.Write(0, [int]$packet)
            Start-Sleep -Milliseconds 10
        }
        $active = Invoke-RestMethod -Uri "$BaseUrl/api/status" -NoProxy
        if ($active.recording.state -ne 'RECORDING' -or $active.simulator -ne 'Assetto Corsa Rally') {
            throw 'The desktop did not select active Rally while EVO was replaying'
        }
        $deadline = [DateTime]::UtcNow.AddSeconds(20)
        do {
            $recording = (Invoke-RestMethod -Uri "$BaseUrl/api/status" -NoProxy).recording
            if ($recording.state -eq 'COMPLETED') { break }
            Start-Sleep -Milliseconds 200
        } while ([DateTime]::UtcNow -lt $deadline)
        if ($recording.state -ne 'COMPLETED') { throw "Standard recording ended in state $($recording.state)" }
        $channels = @(Get-ChildItem -LiteralPath $OutputDirectory -Filter '*-channels.json')
        if ($channels.Count -ne 1) { throw 'Expected one compact channel manifest' }
        $manifest = Get-Content -LiteralPath $channels[0].FullName -Raw | ConvertFrom-Json
        if ($manifest.status.state -ne 'COMPLETED' -or $manifest.status.written -lt 10 -or
            @($manifest.pages | Where-Object available).Count -ne 2) { throw 'Incomplete compact channel recording' }
        if (@(Get-ChildItem -LiteralPath $OutputDirectory -Filter '*-probe.*').Count) { throw 'Unexpected raw capture' }
        $analysis = Invoke-RestMethod -Uri "$BaseUrl/api/sessions/$($recording.recordingId)/analysis" -NoProxy
        if ($analysis.steeringRangeDegrees -ne 1080) {
            throw 'The packaged app did not recover the Rally steering range from the test save'
        }
        if ($analysis.samples.Count -lt 2 -or $analysis.trajectory.Count -lt 2 -or
            $analysis.trajectory[-1][12] -lt 5 -or $analysis.instruments.Count -lt 2 -or
            $analysis.instruments[0][5][1] -ne 29) { throw 'The packaged dashboard could not analyze the captured channels' }
        $detail = Invoke-RestMethod -Uri "$BaseUrl/api/sessions/$($recording.recordingId)/analysis/trajectory?time=2" -NoProxy
        $candidateFound = $false
        foreach ($wheelSample in $detail.wheels) {
            $rpm = $wheelSample[1]
            $flags = $wheelSample[2]
            if ($null -ne $flags -and $flags[0] -eq $true -and $flags[1] -eq $false -and
                $flags[2] -eq $false -and $flags[3] -eq $false -and
                [Math]::Abs($rpm[0] - 95.5) -lt 1 -and [Math]::Abs($rpm[1] - 573) -lt 1) {
                $candidateFound = $true
                break
            }
        }
        if (!$candidateFound) { throw 'The recorded braking interval did not isolate the slow wheel' }
        return $recording.recordingId
    } finally {
        for ($i = $owned.Count - 1; $i -ge 0; $i--) { $owned[$i].Dispose() }
    }
}

function Test-GameSwitch([string] $BaseUrl, [string] $OutputDirectory) {
    $guard = @{'X-Race-Logger' = '1'}
    $pom = [xml](Get-Content -LiteralPath (Join-Path $PSScriptRoot '../../pom.xml') -Raw)
    $expectedVersion = [string] $pom.project.version
    $reportedVersion = (Invoke-RestMethod -Uri "$BaseUrl/api/version" -NoProxy).version
    if ($reportedVersion -ne $expectedVersion) {
        throw "The packaged app version is '$reportedVersion', expected '$expectedVersion'"
    }
    $deadline = [DateTime]::UtcNow.AddSeconds(5)
    do {
        $status = Invoke-RestMethod -Uri "$BaseUrl/api/status" -NoProxy
        if ($status.autoRecording.enabled) { break }
        Start-Sleep -Milliseconds 100
    } while ([DateTime]::UtcNow -lt $deadline)
    if ($status.simulator -or $status.recording.state -ne 'IDLE' -or !$status.autoRecording.enabled) {
        throw 'The desktop should wait for either game with automatic recording enabled'
    }
    # A harmless process with the game's executable name exercises real Windows process discovery.
    # The fixture retains the mappings after this process exits, just as a reader retains game pages.
    $fixtureExe = Join-Path $smokeDirectory 'AssettoCorsaEVO.exe'
    Copy-Item (Join-Path $env:SystemRoot 'System32/ping.exe') $fixtureExe
    $publisher = Start-Process -FilePath $fixtureExe -ArgumentList @('-t', '127.0.0.1') `
        -WindowStyle Hidden -RedirectStandardOutput (Join-Path $smokeDirectory 'publisher.log') -PassThru
    $owned = [System.Collections.Generic.List[System.IDisposable]]::new()
    function New-FixturePage([string] $name, [int] $bytes) {
        $map = [IO.MemoryMappedFiles.MemoryMappedFile]::CreateNew($name, $bytes)
        $owned.Add($map)
        $accessor = $map.CreateViewAccessor()
        $owned.Add($accessor)
        return $accessor
    }
    try {
        $rally = New-FixturePage 'Local\acpmf_physics' 800
        $physics = New-FixturePage 'Local\acevo_pmf_physics' 800
        $graphics = New-FixturePage 'Local\acevo_pmf_graphics' 3944
        $staticPage = New-FixturePage 'Local\acevo_pmf_static' 512
        $graphics.Write(4, [int]1) # An EVO replay must not block or trigger a Rally recording.
        $physics.Write(20, [int]3210)
        $physics.Write(28, [single]86)
        $rallyId = Test-StandardRecording $BaseUrl $OutputDirectory $rally $physics $graphics
        $clock = [Diagnostics.Stopwatch]::StartNew()
        $track = [Text.Encoding]::UTF8.GetBytes('EVO fixture')
        $staticPage.WriteArray(136, $track, 0, $track.Length)
        Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/recording/labels" -NoProxy -Headers $guard `
            -ContentType 'application/json' -Body '{"track":"","car":"Fixture car"}' | Out-Null
        $physics.Write(4, [single]0.25)
        $physics.Write(8, [single]0.125)
        $wheelOmega = [single[]]@(-10, 20, 30, 40)
        for ($wheel = 0; $wheel -lt 4; $wheel++) {
            $physics.Write(104 + 4 * $wheel, $wheelOmega[$wheel])
        }
        # Sample tyre channels from the AC EVO full physics page.
        $physics.Write(88, [single]27.1)
        $physics.Write(92, [single]27.3)
        $physics.Write(96, [single]26.8)
        $physics.Write(100, [single]27.0)
        $physics.Write(152, [single]87.5)
        $physics.Write(156, [single]88.0)
        $physics.Write(160, [single]85.0)
        $physics.Write(164, [single]86.3)
        $physics.Write(640, [single]0.10)
        $physics.Write(644, [single]0.12)
        $physics.Write(648, [single]0.08)
        $physics.Write(652, [single]0.15)
        $graphics.Write(45, [byte]1)
        $physics.Write(24, [single](-0.25))
        $graphics.Write(156, [int](-90)) # Signed steering angle independent of the physics tyre at 156.
        $packet = $physics.ReadInt32(0)
        foreach ($state in @(1, 2)) {
            $graphics.Write(4, [int]$state) # REPLAY, then LIVE; physics changes in both phases.
            $clock.Restart()
            while ($clock.Elapsed.TotalSeconds -lt 3) {
                $packet++
                $graphics.Write(0, [int]$packet)
                $physics.Write(0, [int]$packet)
                Start-Sleep -Milliseconds 10
            }
            $status = Invoke-RestMethod -Uri "$BaseUrl/api/status" -NoProxy
            if ($state -eq 1 -and ($status.recording.state -ne 'COMPLETED' -or $status.recording.recordingId -ne $rallyId)) {
                throw 'EVO replay or a stale Rally page started another recording'
            }
            if ($state -eq 2 -and ($status.recording.state -ne 'RECORDING' -or $status.simulator -ne 'Assetto Corsa EVO')) {
                throw 'The same desktop did not select EVO on LIVE driving'
            }
        }
        $evoId = $status.recording.recordingId
        # A second active game must not change the source of the current recording.
        $rally.Write(28, [single]199)
        $rallyPacket = $rally.ReadInt32(0)
        $clock.Restart()
        while ($clock.Elapsed.TotalSeconds -lt 1.2) {
            $rally.Write(0, [int](++$rallyPacket))
            $graphics.Write(0, [int](++$packet))
            $physics.Write(0, [int]$packet)
            Start-Sleep -Milliseconds 10
        }
        $status = Invoke-RestMethod -Uri "$BaseUrl/api/status" -NoProxy
        if ($status.simulator -ne 'Assetto Corsa EVO' -or $status.recording.recordingId -ne $evoId) {
            throw 'Active Rally replaced a running EVO recording'
        }
        # EVO menu/PAUSE must not finalize the active capture.
        $graphics.Write(4, [int]3)
        $physics.Write(28, [single]177) # This changed value must never enter the CSV during PAUSE.
        # Status is published periodically; a pre-pause UI snapshot can lag real captured samples.
        $deadline = [DateTime]::UtcNow.AddSeconds(3)
        do {
            $pauseStart = (Invoke-RestMethod -Uri "$BaseUrl/api/status" -NoProxy).recording
            if ($pauseStart.message -like 'EVO paused:*') { break }
            Start-Sleep -Milliseconds 100
        } while ([DateTime]::UtcNow -lt $deadline)
        if ($pauseStart.message -notlike 'EVO paused:*') { throw 'EVO did not enter in-session PAUSE' }
        $beforePause = $pauseStart.diagnostics.capturedSamples
        $clock.Restart()
        while ($clock.Elapsed.TotalSeconds -lt 6.0) {
            Start-Sleep -Milliseconds 100
        }
        $paused = (Invoke-RestMethod -Uri "$BaseUrl/api/status" -NoProxy).recording
        if ($paused.state -ne 'RECORDING' -or $paused.recordingId -ne $evoId) {
            throw 'EVO menu must keep the original capture open'
        }
        if ($paused.diagnostics.capturedSamples -ne $beforePause) {
            throw 'Non-LIVE physics was recorded during EVO pause'
        }
        if (@(Get-ChildItem -LiteralPath $OutputDirectory -Filter '*-diagnostics.json').Count -ne 1) {
            throw 'Paused EVO incorrectly created a completed recording'
        }

        $physics.Write(28, [single]86)
        $physics.Write(24, [single]0.25)
        $graphics.Write(156, [int]90)
        $graphics.Write(4, [int]2) # LIVE resumes the very same CSV.
        $clock.Restart()
        while ($clock.Elapsed.TotalSeconds -lt 1.2) {
            $graphics.Write(0, [int](++$packet))
            $physics.Write(0, [int]$packet)
            Start-Sleep -Milliseconds 10
        }
        $resumed = (Invoke-RestMethod -Uri "$BaseUrl/api/status" -NoProxy).recording
        if ($resumed.state -ne 'RECORDING' -or $resumed.recordingId -ne $evoId -or
                $resumed.samples -le $paused.samples + 5) {
            throw 'EVO LIVE did not resume capture using the previous UUID'
        }
        # Exit while OFF, then retain all mappings with frozen bytes. This used to wait 30 minutes.
        $graphics.Write(4, [int]0)
        $publisher.Kill()
        $publisher.WaitForExit()
        $deadline = [DateTime]::UtcNow.AddSeconds(5)
        do {
            $finished = (Invoke-RestMethod -Uri "$BaseUrl/api/status" -NoProxy).recording
            if ($finished.state -eq 'COMPLETED') { break }
            Start-Sleep -Milliseconds 100
        } while ([DateTime]::UtcNow -lt $deadline)
        if ($finished.state -ne 'COMPLETED' -or $finished.recordingId -ne $evoId) {
            throw 'EVO process exit did not finalize the CSV while its mappings were still readable'
        }
        $diagnostics = Invoke-RestMethod -Uri "$BaseUrl/api/sessions/$evoId/diagnostics" -NoProxy
        if ($diagnostics.terminationReason -ne 'SESSION_ENDED') { throw 'Incorrect EVO exit reason' }
        Test-SavedEvoAnalysis $BaseUrl $evoId $OutputDirectory # Visible without restarting the logger.
        return $evoId
    } finally {
        if (!$publisher.HasExited) { $publisher.Kill(); $publisher.WaitForExit() }
        $publisher.Dispose()
        for ($i = $owned.Count - 1; $i -ge 0; $i--) { $owned[$i].Dispose() }
    }
}

function Test-SavedEvoAnalysis([string] $BaseUrl, [string] $Id, [string] $OutputDirectory) {
    $history = Invoke-RestMethod -Uri "$BaseUrl/api/analysis/sessions" -NoProxy
    $row = @($history | Where-Object id -EQ $Id)
    if ($row.Count -ne 1 -or $row[0].track -ne 'EVO fixture' -or $row[0].car -ne 'Fixture car') {
        throw 'EVO recording or labels missing from history after restart'
    }
    $diagnostics = Invoke-RestMethod -Uri "$BaseUrl/api/sessions/$Id/diagnostics" -NoProxy
    $evoCsv = Join-Path $OutputDirectory $diagnostics.recordingFile.fileName
    $stem = [IO.Path]::GetFileNameWithoutExtension($evoCsv)
    $related = @(Get-ChildItem -LiteralPath $OutputDirectory -File | Where-Object {
        $_.Name.StartsWith($stem + '-channels.') -or $_.Name.StartsWith($stem + '-probe.')
    })
    if ($related.Count) { throw 'Rally sidecar emitted for an EVO recording' }
    if (@(Get-ChildItem -LiteralPath $OutputDirectory -Filter '*-diagnostics.json').Count -ne 2) {
        throw 'Expected one finalized recording per game, including EVO menu time'
    }
    $rows = @(Import-Csv -LiteralPath $evoCsv)
    if ($rows.Count -lt 10 -or @($rows | Where-Object { [double]$_.speed_kmh -ne 86 }).Count) {
        throw 'EVO CSV was incomplete or included non-LIVE physics'
    }
    $columns = @($rows[0].PSObject.Properties)
    if ($columns.Count -ne 46 -or [double]$rows[0].gas -ne .25 -or
            [double]$rows[0].brake -ne .125 -or [int]$rows[0].rpm -ne 3210) {
        throw 'EVO primary CSV schema or physics values differ'
    }
    if ([int]$rows[0].evo_steer_degrees -ne -90 -or [int]$rows[-1].evo_steer_degrees -ne 90 -or
            [double]$rows[0].steering_raw -ne -0.25 -or [double]$rows[-1].steering_raw -ne 0.25) {
        throw 'Signed EVO steering angles or normalized inputs are missing'
    }
    if ([int]$rows[0].evo_status -ne 2 -or [int]$rows[0].evo_graphics_packet_id -le 0) {
        throw 'Extended EVO graphics diagnostics are missing'
    }
    $wheelOmega = @(-10, 20, 30, 40)
    for ($i = 0; $i -lt 4; $i++) {
        $column = $columns[9 + $i]
        $wheelName = @('fl', 'fr', 'rl', 'rr')[$i]
        if ($column.Name -ne "evo_wheel_$($wheelName)_rad_s" -or [double]$column.Value -ne $wheelOmega[$i]) {
            throw 'Incorrect EVO wheel name, order or sign in CSV'
        }
    }
    if ([Math]::Abs([double]$rows[0].evo_tyre_pressure_fl_psi - 27.1) -gt .01 -or
            [Math]::Abs([double]$rows[0].evo_tyre_core_fl_c - 87.5) -gt .01 -or
            [int]$rows[0].evo_tc_active -ne 1) {
        throw 'Extended EVO tyre pressures, core temperatures or TC flag are missing'
    }
    $labels = $diagnostics.recordingFile.metadata
    if ($diagnostics.trigger -ne 'AUTOMATIC' -or $labels.trackOrigin -ne 'SIMULATOR' -or $labels.carOrigin -ne 'USER') {
        throw 'EVO recording trigger or label provenance missing after restart'
    }
    $overview = Invoke-RestMethod -Uri "$BaseUrl/api/sessions/$Id/analysis" -NoProxy
    if ($overview.samples.Count -lt 2 -or $overview.trajectory.Count -ne 0) {
        throw 'EVO baseline analysis expected controls and no unverified trajectory'
    }
    if ($null -ne $overview.steeringRangeDegrees) { throw 'Rally steering settings leaked into EVO' }
    if ($overview.steeringDegrees.Count -lt 2 -or $overview.steeringDegrees[0][1] -ne -90 -or
            $overview.steeringDegrees[-1][1] -ne 90) {
        throw 'EVO steering angles were not restored from the CSV'
    }
    $detail = Invoke-RestMethod -Uri "$BaseUrl/api/sessions/$Id/analysis/trajectory?time=0.5" -NoProxy
    if ($detail.wheels.Count -lt 1) { throw 'EVO wheel detail was not restored from the CSV' }
    $wheelOmega = @(-10, 20, 30, 40)
    foreach ($sample in $detail.wheels) {
        if ($sample[1].Count -ne 4 -or $null -ne $sample[2]) { throw 'Unexpected EVO wheel assessment' }
        for ($i = 0; $i -lt 4; $i++) {
            $expectedRpm = $wheelOmega[$i] * 60 / (2 * [Math]::PI)
            if ([Math]::Abs([double]$sample[1][$i] - $expectedRpm) -gt 0.55) { throw 'Incorrect EVO RPM in history' }
        }
    }
}

$process = $null
$pages = [System.Collections.Generic.List[System.Net.WebSockets.ClientWebSocket]]::new()
try {
    New-RallySettingsFixture
    $startupLog = Join-Path $smokeDirectory 'startup-timeout.log'
    $process = Start-Desktop $startupLog @('--server.port=0', '--race-logger.desktop.startup-timeout-seconds=1')
    Assert-CleanExit $process $startupLog 45000
    $process.Dispose()
    $process = $null

    $listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
    try {
        $listener.Start()
        $port = $listener.LocalEndpoint.Port
    } finally { $listener.Stop() }
    $base = "http://127.0.0.1:$port"
    $pagesLog = Join-Path $smokeDirectory 'dashboard-pages.log'
    $recordings = Join-Path $smokeDirectory 'recordings'
    $process = Start-Desktop $pagesLog @("--server.port=$port", '--race-logger.desktop.close-grace-seconds=1',
                                       '--race-logger.desktop.startup-timeout-seconds=30',
                                       ('"--race-logger.recording-directory={0}"' -f $recordings))
    Wait-DesktopReady $process $base
    for ($i = 0; $i -lt 2; $i++) {
        $page = [System.Net.WebSockets.ClientWebSocket]::new()
        $pages.Add($page)
        $page.Options.SetRequestHeader('Origin', $base)
        $timeout = [System.Threading.CancellationTokenSource]::new(5000)
        try {
            $page.ConnectAsync([uri] "ws://127.0.0.1:$port/api/application/presence", $timeout.Token).GetAwaiter().GetResult()
        } finally { $timeout.Dispose() }
    }
    $evoId = Test-GameSwitch $base $recordings
    Close-Page $pages[0]
    Start-Sleep -Milliseconds 1500 # Longer than close grace: the other page must retain the server.
    if ($process.HasExited) { throw 'Closing one of two dashboard pages stopped the desktop' }
    $response = Invoke-WebRequest -Uri "$base/api/status" -NoProxy -TimeoutSec 5
    if ($response.StatusCode -ne 200) { throw 'The remaining dashboard page lost the HTTP API' }
    Close-Page $pages[1]
    Assert-CleanExit $process $pagesLog 20000
    $process.Dispose()
    $process = $null

    # The same launcher restores both games' recordings and supports Exit without a page WebSocket.
    $exitLog = Join-Path $smokeDirectory 'explicit-exit.log'
    $process = Start-Desktop $exitLog @("--server.port=$port", '--race-logger.desktop.startup-timeout-seconds=30',
                                      ('"--race-logger.recording-directory={0}"' -f $recordings))
    Wait-DesktopReady $process $base
    Test-SavedEvoAnalysis $base $evoId $recordings
    $result = Invoke-RestMethod -Method Post -Uri "$base/api/application/shutdown?wait=true" -NoProxy `
        -Headers @{'X-Race-Logger' = '1'} -TimeoutSec 15
    if ($result.shutdownResult -ne 'FINISHED') { throw 'Desktop did not confirm that it is safe to close the tab' }
    Assert-CleanExit $process $exitLog 20000
    Write-Output 'Windows package passed Rally/EVO capture, saved analysis, page lifetime and confirmed exit checks.'
} catch {
    Get-ChildItem -LiteralPath $smokeDirectory -Filter '*.log' | ForEach-Object {
        Get-Content -LiteralPath $_.FullName -Tail 100 | Write-Host
    }
    throw
} finally {
    foreach ($page in $pages) { $page.Dispose() }
    if ($null -ne $process) {
        if (!$process.HasExited) { $process.Kill($true); $process.WaitForExit() }
        $process.Dispose()
    }
    Remove-Item -LiteralPath $smokeDirectory -Recurse -Force
}
