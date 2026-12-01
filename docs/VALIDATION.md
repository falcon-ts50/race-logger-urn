# Windows validation

1. Build on JDK 25: mvn clean package.
2. Enter an active Assetto Corsa Rally driving session.
3. Run: java --enable-native-access=ALL-UNNAMED -jar target/race-logger-0.1.0-SNAPSHOT.jar telemetry.csv 60
4. While stationary, separately press accelerator, brake, turn the steering wheel and change gears. Then drive normally.
5. Confirm the CSV fields match the observed game values, and record game version, car, and operating system. Raw steering/gear units are not yet established.
6. Review console counters: samples, approximate forward packet gaps, ID discontinuities, unstable reads. Gaps assume IDs increment by one; verify that assumption. Double-read detection is best effort.
7. Repeat with the game not running, and with an existing CSV path; the app must fail without modifying the existing file.
8. Check behavior if the session ends or the game exits: recording should stop after stale timeout. The mapping can remain alive while the reader holds its handle.
9. Send the CSV and console summary for analysis. Do not publish private telemetry unless intended.

The initial synchronous CSV writer and sleep-based poll loop are deliberately simple. No throughput guarantee until profiling on the gaming machine.
