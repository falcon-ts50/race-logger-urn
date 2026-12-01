# Race Logger

Local telemetry server for racing simulators, beginning with Assetto Corsa Rally. Java 25, Spring Boot 4.2, embedded Tomcat, browser UI, Windows x64 read-only FFM adapter.

## Windows portable version
Download the RaceLogger-Windows-x64 artifact from a successful GitHub Actions build. Extract the complete directory and run RaceLogger.exe. A console stays open and the browser opens at http://127.0.0.1:8080/. No separate JVM is needed. If the browser does not open, navigate to that URL. Close the console or stop the Java process to shut down the server.

Start the game and enter an active driving session. Click Start recording, drive, click Stop recording, then download a CSV from the saved recordings list. Recordings default to ~/RaceLogger/recordings. A failed or interrupted recording may leave a partial CSV.

## Development
JDK 25 and Maven 3.9+:
```sh
mvn clean verify
java --enable-native-access=ALL-UNNAMED -jar target/race-logger-0.1.0-SNAPSHOT.jar
```
Open http://127.0.0.1:8080/. Linux can start the server and inspect/export files, but native capture is Windows x64 only. Use --server.port=8090 to change the port and --race-logger.recording-directory=/your/path to change storage.

## API
GET /api/status, /api/telemetry/live, /api/sessions, /api/sessions/{id}/export.
POST /api/recording/start and /api/recording/stop require header X-Race-Logger: 1. Mutations are asynchronous; poll status. The server binds to loopback by default. Keep it local.

## Limitations
The native physics prefix, real sample rate, gear and steering units still require actual game validation. Start is manual; live values exist during recording only. The recorder stops after 5 seconds without a changed packet or after one hour. Capture and CSV writing currently share one platform thread. No WebSocket, session detection, coordinates or advanced analysis yet. See [architecture](docs/ARCHITECTURE.md), [roadmap](docs/ROADMAP.md) and [validation](docs/VALIDATION.md).
