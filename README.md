# Race Logger

Local telemetry server for racing simulators, beginning with Assetto Corsa Rally. Java 25, Spring Boot 4.2, embedded Tomcat, browser UI, Windows x64 read-only FFM adapter.

## Windows portable version
Download the RaceLogger-Windows-x64 artifact from a successful GitHub Actions build. Extract the complete directory and run RaceLogger.exe. A console stays open and the browser opens at http://127.0.0.1:8080/. No separate JVM is needed. If the browser does not open, navigate to that URL. Close the console or stop the Java process to shut down the server.

Start the game and enter an active driving session. Click Start recording, drive, click Stop recording, then download a CSV from the saved recordings list. Download the diagnostics JSON after completion and before starting another recording; diagnostics are held in memory for the most recent run. Recordings default to ~/RaceLogger/recordings. A failed or interrupted recording may leave a partial CSV.

## Development
JDK 25 and Maven 3.9+:
```sh
mvn clean verify
java --enable-native-access=ALL-UNNAMED -jar target/race-logger-0.1.0-SNAPSHOT.jar
```
Open http://127.0.0.1:8080/. Linux can start the server and inspect/export files, but native capture is Windows x64 only. Use --server.port=8090 to change the port and --race-logger.recording-directory=/your/path to change storage.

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
POST /api/recording/start and /api/recording/stop require header X-Race-Logger: 1. Mutations are asynchronous; poll status. The server binds to loopback by default. Keep it local.

## Limitations
An initial real-game capture yielded plausible physics values; exact field units and the new capture rate remain to be validated. Start is manual; live values exist during recording only. Recording stops after five seconds without changed packets, one hour, manual stop, or an experimental sustained all-zero frame heuristic after prior driving. The latter is not authoritative session status and can be disabled. No WebSocket, graphics coordinates or advanced analysis yet. See [architecture](docs/ARCHITECTURE.md), [roadmap](docs/ROADMAP.md) and [validation](docs/VALIDATION.md).
