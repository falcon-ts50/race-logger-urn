# Validation

1. Build on JDK 25: mvn clean verify. On either platform, start the JAR and verify that the UI and GET /api/status work.
2. On Windows, extract the portable artifact and run RaceLogger.exe. Browser should open at http://127.0.0.1:8080/ (otherwise open manually).
3. Without the game, start a recording and verify FAILED status without creating a CSV.
4. Enter an active AC Rally session and click Start recording. While stationary, separately move the accelerator, brake, steering and gears. Then drive normally and stop recording.
5. Download CSV, verify values against the game, note the game version/car/OS and diagnostic counts. Raw steering/gear/fuel conventions require verification.
6. Check a second recording and that Stop flushes and closes the file; verify that active CSV files cannot be exported.
7. Exit the game during recording: the stale timeout should end capture after 5 seconds without a changed packet.
8. Stop the application during recording and check graceful termination. In a hard kill, a partial CSV may remain.
9. Send CSV plus diagnostic counts for analysis. Do not publish private recordings unintentionally.

Rate is observed samples / elapsed time, not an assurance of 333 Hz. Gap estimate assumes sequential packet IDs; confirm this with real data. The double-read consistency check is best effort.
