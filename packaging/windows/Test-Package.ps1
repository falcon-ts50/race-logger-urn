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

function Start-Desktop([string] $LogPath, [string[]] $ExtraArguments) {
    $arguments = @('--race-logger.open-browser=false', '--race-logger.auto-record.enabled=false',
                   ('"--logging.file.name={0}"' -f $LogPath)) + $ExtraArguments
    return Start-Process -FilePath $mainExe -ArgumentList $arguments -PassThru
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

$process = $null
$pages = [System.Collections.Generic.List[System.Net.WebSockets.ClientWebSocket]]::new()
try {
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
    $process = Start-Desktop $pagesLog @("--server.port=$port", '--race-logger.desktop.close-grace-seconds=1',
                                       '--race-logger.desktop.startup-timeout-seconds=30')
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
    Close-Page $pages[0]
    Start-Sleep -Milliseconds 1500 # Longer than close grace: the other page must retain the server.
    if ($process.HasExited) { throw 'Closing one of two dashboard pages stopped the desktop' }
    $response = Invoke-WebRequest -Uri "$base/api/status" -NoProxy -TimeoutSec 5
    if ($response.StatusCode -ne 200) { throw 'The remaining dashboard page lost the HTTP API' }
    Close-Page $pages[1]
    Assert-CleanExit $process $pagesLog 20000
    $process.Dispose()
    $process = $null

    # The interactive exit request also works when the page has no presence WebSocket.
    $exitLog = Join-Path $smokeDirectory 'explicit-exit.log'
    $process = Start-Desktop $exitLog @("--server.port=$port", '--race-logger.desktop.startup-timeout-seconds=30')
    Wait-DesktopReady $process $base
    $result = Invoke-RestMethod -Method Post -Uri "$base/api/application/shutdown?wait=true" -NoProxy `
        -Headers @{'X-Race-Logger' = '1'} -TimeoutSec 15
    if ($result.shutdownResult -ne 'FINISHED') { throw 'Desktop did not confirm that it is safe to close the tab' }
    Assert-CleanExit $process $exitLog 20000
    Write-Output 'Windows package passed launcher, startup timeout, page lifetime and confirmed exit checks.'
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
