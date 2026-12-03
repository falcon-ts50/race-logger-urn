# Race Logger

Local telemetry server for racing simulators, beginning with Assetto Corsa Rally. Java 25, Spring Boot 4.2, embedded Tomcat, browser UI, Windows x64 read-only FFM adapter.

## Windows portable version
Download the RaceLogger-Windows-x64 artifact from a successful GitHub Actions build. Extract the complete directory and run RaceLogger.exe. After the server is ready, Google Chrome opens the dashboard at http://127.0.0.1:8080/ (or your configured port). A console stays open; no separate JVM is needed. Chrome is searched for in the standard per-user and machine-wide installation directories. If it is unavailable or cannot launch, the app tries the system browser and logs the URL. Close the console or stop the Java process to shut down the server.

Automatic recording is enabled by default. Launch Race Logger before or during the game, enter a driving session, and recording starts when fresh physics packets show an idling engine or a moving car. No CSV is created while waiting for the game or inactive telemetry. When a session ends, the file is closed and the app waits for the next session. The dashboard shows the detection state and lets you enable or disable automation.

**Stop recording pauses automation**, so it cannot immediately restart the same session. Use **Enable auto recording** to resume detection. **Start recording** starts a manual recording and also pauses automation. Disabling automation by itself leaves any current recording running.

Download CSV files from the saved recordings list. Download the diagnostics JSON after completion and before another recording starts automatically or manually; diagnostics are held in memory for the most recent run. Recordings default to ~/RaceLogger/recordings. A failed or interrupted recording may leave a partial CSV.

Useful PowerShell overrides:

```powershell
# Manual recording only
.\RaceLogger.exe --race-logger.auto-record.enabled=false
# Do not open a browser
.\RaceLogger.exe --race-logger.open-browser=false
# Custom Chrome installation and HTTP port
.\RaceLogger.exe "--race-logger.chrome-executable=D:\Apps\Google Chrome\Application\chrome.exe" --server.port=8090
```

Browser settings do not install Chrome or change the Windows default browser. Automatic opening is enabled in the packaged executable; for a development JAR, opt in with `--race-logger.open-browser=true`.

## Automatic session detection

The current detector is a physics-based heuristic, not the exact start-line or green-light event. It requires at least three observations of advancing packet IDs, sustained for at least 300 ms, with `rpm > 0` or `speed_kmh > 0.5`. Idle probing runs every 100 ms; actual start latency also includes scheduling and opening the recorder. A stationary countdown with a running engine qualifies. A frozen packet, inconsistent read, non-finite field or packet discontinuity resets confirmation. Existing active sessions can be detected when the app launches.

The recorder finishes after five seconds without new packets or five seconds of all-zero frames after prior active telemetry, then resumes waiting. An aborted countdown can therefore finish without the car ever moving. A recording failure or the one-hour recording limit pauses automatic recording until you explicitly enable it again.

If the game disappears between session detection and capture opening, automatic mode returns to waiting without creating a CSV. Confirmed activity also carries across that handoff, so exiting to zero telemetry before the collector's first read still arms the end timeout. An unavailable source is distinguished from unexpected native, timer and storage errors, which pause automation.

There is no validated Rally graphics/session flag yet: replays or other AC-compatible telemetry may also qualify, short restarts without a detectable inactive period may remain in one CSV, and a pause that freezes packets for over five seconds can split a session into multiple files. Please validate these transitions on your game version.

Settings: `--race-logger.auto-record.enabled` (default true), `--race-logger.auto-record.poll-interval-millis` (20..1000, default 100), and `--race-logger.auto-record.start-delay-millis` (100..5000, default 300). The UI switch changes the current app instance only; use the startup property to change the next launch.

## Development
JDK 25 and Maven 3.9+:
```sh
mvn clean verify
java --enable-native-access=ALL-UNNAMED -jar target/race-logger-0.1.0-SNAPSHOT.jar
```
Open http://127.0.0.1:8080/. Linux can start the server and inspect/export files, but native capture is Windows x64 only. Use --server.port=8090 to change the port and --race-logger.recording-directory=/your/path to change storage.

### Branch naming

New task branches use `feature/YYYY-MM-DD-NN-short-description`, for example `feature/2026-12-03-01-code-review`. The date is the task's start date in Moscow time; `NN` is its zero-padded sequence for that day. Features, fixes and maintenance share this prefix, so alphabetical ordering also shows the order in which tasks started. A task keeps its identifier across later days, and the PR title begins with the same identifier. See [development instructions](AGENTS.md).

## Capture timing experiment

On Windows the default AUTO mode uses a native high-resolution one-shot waitable timer via FFM. The requested relative delay is 500 microseconds; actual polling rate depends on overhead and scheduling. CSV writes run on a separate platform thread with an 8192-slot SPSC queue. A full queue drops the newest sample and counts it separately from source packet gaps. Stop drains the queue and closes the file.

Compare timer modes by restarting the app from PowerShell with Spring Boot command-line properties:

```powershell
.\RaceLogger.exe --race-logger.capture.timer=JAVA_PARK
```

For the high-resolution run, close the previous server, then:

```powershell
.\RaceLogger.exe --race-logger.capture.timer=WINDOWS_HIGH_RES
```

Other settings: `--race-logger.capture.poll-interval-micros` (100..10000, default 500), `--race-logger.capture.queue-capacity` (power of two, 2..65536, default 8192), `--race-logger.capture.zero-frame-timeout-seconds` (0..60, default 5; 0 disables the experimental end detection). AUTO on Windows fails visibly if the native timer cannot be opened, rather than silently changing the timing experiment. On Linux, AUTO chooses JAVA_PARK.

The UI and diagnostics JSON expose requested delay, actual wait/read/sample interval/write timings, observed capture rate, estimated source gaps, writer count, queue drops and peak occupancy. Compare the same game settings and similar driving duration. See [validation](docs/VALIDATION.md).

## API
GET /api/status, /api/telemetry/live, /api/sessions, /api/sessions/{id}/export.
POST /api/recording/start, /api/recording/stop and /api/recording/auto/{true|false} require header X-Race-Logger: 1. GET /api/status includes `autoRecording` (enabled, state, message). Capture start/stop are asynchronous; poll status. Disabling automation does not stop capture. The server binds to loopback by default. Keep it local.

## Limitations
An initial real-game capture yielded plausible physics values; exact field units, automatic session transitions and the new capture rate remain to be validated. Live values exist during recording only. Recording stops after five seconds without changed packets, one hour, manual stop, or the experimental sustained all-zero frame heuristic after prior active telemetry. The latter is not authoritative session status and can be disabled. No WebSocket, graphics coordinates or advanced analysis yet. See [architecture](docs/ARCHITECTURE.md), [roadmap](docs/ROADMAP.md) and [validation](docs/VALIDATION.md).
