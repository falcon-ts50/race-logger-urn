# Race Logger

Local, offline telemetry recorder and analysis tool for racing simulators, starting with Assetto Corsa Rally.

## Experimental PoC (Windows x64)

Requirements: JDK 25 and Maven 3.9+. Start the game and enter an active driving session before running the recorder.

```powershell
mvn clean package
java --enable-native-access=ALL-UNNAMED -jar target/race-logger-0.1.0-SNAPSHOT.jar telemetry.csv 60
```

Arguments: output CSV path (must not already exist) and recording duration in seconds (default: 60). The recorder opens the existing physics mapping read-only, writes changed packet IDs, and exits after the requested duration or 5 seconds without a new packet. CSV timestamps are elapsed monotonic nanoseconds, not game timestamps. Gear and steering values are raw, pending validation.

This is an experimental reader, not a finished recorder. The layout is a candidate based on the published Assetto Corsa shared-memory reference; it must be confirmed against the installed Rally version. No game installation, native DLL compilation, or server is required for the PoC.

See [architecture](docs/ARCHITECTURE.md), [roadmap](docs/ROADMAP.md) and [validation checklist](docs/VALIDATION.md).
