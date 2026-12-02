# Validation

1. Build on JDK 25: mvn clean verify. On either platform, start the JAR and verify that the UI and GET /api/status work.
2. On Windows, extract the portable artifact and run RaceLogger.exe. Browser should open at http://127.0.0.1:8080/ (otherwise open manually).
3. Without the game, start a recording and verify FAILED status without creating a CSV.
4. Enter an active AC Rally session and click Start recording. While stationary, separately move the accelerator, brake, steering and gears. Then drive normally and stop recording.
5. Download CSV, verify values against the game, note the game version/car/OS and diagnostic counts. Raw steering/gear/fuel conventions require verification.
6. Check a second recording and that Stop flushes and closes the file; verify that active CSV files cannot be exported.
7. Exit the game during recording: the stale timeout should end capture after 5 seconds without a changed packet. If IDs keep advancing but all physical fields become zero, the experimental heuristic should stop after 5 seconds of observed zero frames, provided speed previously exceeded 5 km/h. Verify normal stopping with the engine running does not trigger it.
8. Stop the application during recording and check graceful termination. In a hard kill, a partial CSV may remain.
9. Download diagnostics JSON before starting another recording. Send CSV plus JSON for analysis. Do not publish private recordings unintentionally.

Rate is observed samples / elapsed time, not an assurance of 333 Hz. Gap estimate assumes sequential packet IDs; confirm this with real data. The double-read consistency check is best effort.

## A/B capture timing experiment

- Use the same Windows machine, simulator version, graphics/FPS settings, car, and special stage. Keep background workload similar.
- Run at least 60 seconds of driving, preferably repeat both modes two or three times. For isolation, use the new build in both cases; only timer mode changes. The previous build is a separate baseline because it also used synchronous CSV.
- Run JAVA_PARK, then WINDOWS_HIGH_RES (see README for PowerShell instructions). Keep the 500-us wait and queue capacity identical. The UI must report the selected timer.
- Compare observed capture Hz, source estimated gaps / (captured + gaps), discontinuities, queue drops, interval p50/p95/p99/max, wait timing and read/write timing. CSV rate uses actual elapsed timestamps; diagnostics elapsed excludes final drain and may include stationary/end-of-session time.
- Compare CPU load and game FPS/frame time using the same measurement tool and route if possible; no hardware measurements are made by CI.
- Initial target: approximately 330–333 captured samples/s during active driving, below 1% source gaps under sequential-ID assumption, zero queue drops, and ~3 ms median intersample interval. These are experimental goals, not guaranteed rates.
- For a successful run the final CSV row count (excluding header) equals status.samples, and capturedSamples = samples + queueDrops. A FAILED run may contain partial data.
- The Windows-only timer smoke test exercises the real WinAPI handle and wait lifecycle without a game. It deliberately does not enforce hard latency limits on a shared runner.
