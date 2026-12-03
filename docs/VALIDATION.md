# Validation

1. Build on JDK 25: mvn clean verify. On either platform, start the JAR and verify that the UI and GET /api/status work.
2. On Windows, extract the portable artifact and run RaceLogger.exe. Chrome should open after server readiness at http://127.0.0.1:8080/. Verify a non-default server.port and a Chrome installation path with spaces. Without Chrome, check the system-browser fallback or logged URL. With open-browser=false, no tab should open.
3. Without the game, verify automatic mode shows a waiting state and creates no CSV. Launch the game afterwards. A deliberate manual Start without the game should still report FAILED without creating a CSV.
4. Enable auto recording and enter an active AC Rally session. It should start during a stationary countdown with a running engine, as well as when Race Logger launches during driving. While stationary, separately move the accelerator, brake, steering and gears. Then drive normally and stop recording. Stop must pause automation until you enable it again.
5. Download CSV, verify values against the game, note the game version/car/OS and diagnostic counts. Raw steering/gear/fuel conventions require verification.
6. Check a second recording and that Stop flushes and closes the file; verify that active CSV files cannot be exported.
7. Exit the game during recording: the stale timeout should end capture after 5 seconds without a changed packet. If IDs keep advancing but all physical fields become zero, the experimental heuristic should stop after 5 seconds of observed zero frames, provided active telemetry was seen. Check both exit after driving and aborting a countdown before movement. Verify normal stopping with the engine running does not trigger it. Enter another session and check automatic restart creates a different CSV.
8. Stop the application during recording and check graceful termination. In a hard kill, a partial CSV may remain.
9. Download diagnostics JSON before starting another recording. Send CSV plus JSON for analysis. Do not publish private recordings unintentionally.
10. Disable automation during capture: capture should continue until Stop or automatic completion. Disable it while detection is confirming: no capture should start. Force a recording-directory error and verify automation pauses with a message, without repeated failed attempts; fix the path and explicitly re-enable to retry.
11. Check pause/resume, game restart, replay, and rapid stage restart behavior on the actual simulator version. There is no authoritative session flag yet. Record unexpected splits, missed boundaries and false starts along with the game version; do not treat synthetic tests as validation of these semantics.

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
