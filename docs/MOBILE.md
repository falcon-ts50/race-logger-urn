# Mobile archive import

The phone owns the recording. The desktop reads [URN mobile schema 1](https://github.com/falcon-ts50/race-logger-urn-vehicle-node/blob/main/mobile/docs/ARCHIVE-FORMAT.md) from a local ZIP. There is no remote upload server, Bluetooth listener or connection to the car from the desktop. Transfer the archive to the computer first.

## Local library

Use **Recording history → Import phone ZIP** while capture is idle. The UI posts one ZIP as the request body to `/api/library/mobile` over the existing loopback connection with the local mutation header. No client path is accepted. The response is `{"id":"…","duplicate":false}`. The following cases have distinct outcomes.

| Case | Result |
|---|---|
| First valid import | HTTP 200. One ZIP is published to `<recording-directory>/mobile/<id>.zip` after validation |
| Exact repeat | HTTP 200 with `duplicate=true`. The existing recording is selected |
| Same ID and different bytes | HTTP 409. The existing ZIP is preserved |
| Invalid container, manifest, rows, counts or checksums | HTTP 422. No recording is added |
| Upload over 64 MiB | HTTP 413 |
| Capture or shutdown overlaps import or analysis | HTTP 423. Retry while idle |

Device UUIDs are retained. The non-UUID session IDs used by the interop tests receive a deterministic namespaced UUID. The original ID remains in the manifest. The mobile namespace is separate from simulator UUIDs, CSV files, diagnostic sidecars and EVO groups. History reads the manifest and diagnostics from each ZIP. The optional `metadata.tyreModel` from the phone profile appears in history. Older archives without it keep their original labels. Opening the recording verifies all members again. During game capture the dashboard uses the existing lightweight simulator index. Full history returns after capture.

## Accepted input

Only the exact schema 1 members are read. The ZIP must use STORE and have no duplicate names or directory paths. The implementation checks CRC-32, SHA-256 coverage, UTF-8, strict JSON, column counts, typed finite readings, monotonic times per channel, source clocks, profile links and diagnostic counts. It accepts completed or interrupted iOS and Android sessions. It does not extract files. Checksums cannot establish who recorded the session.

Import limits are 64 MiB for the archive and total member bytes, 256 KiB per JSON or README, 2 KiB for checksums, 64 sources, 256 channels, 100,000 observations, 10,000 events and 24 hours on the session timeline. These bound desktop resource use. The current mobile capture itself is limited to 60 seconds.

## Reading the plots

The mobile endpoint preserves original timestamps, values, units, quality, source descriptors and events. Display conversions include m/s to km/h, acceleration to g, wheel rad/s to rpm and steering radians to degrees. Accelerometer readings in native phone axes include gravity. Decoded vehicle signals require a separate source. Brake pressure is in bar and remains separate from pedal travel. GPS speed and ECU speed are distinct channels.

The cursor shows the latest valid observation for at most one nominal period. Invalid samples, explicit disconnects and gaps greater than 1.5 nominal periods break chart lines. No values are inserted into the archive. The route is a local equirectangular plot of matching latitude and longitude observations from the same source and timestamp. It is intended for short routes. No coordinates are sent to a map service.

## Interoperability check

1. In the mobile repository run `./gradlew :core:jvmTest` from `mobile/`. Keep generated ZIPs out of Git.
2. In the desktop app import `phone.zip`, `partial.zip` and `extended.zip` from `mobile/core/build/fixtures/`. The 60-second fixtures contain 6, 8 and 17 channels respectively. All must be marked synthetic.
3. At 25 seconds the latter two have no ECU speed. Phone position speed remains available. At 30 seconds the adapter resumes. Check zero brake pressure and false ABS separately from missing readings.
4. Import one ZIP twice, restart, and download the retained copy. Verify three rows and byte-identical exports. Switch to a simulator recording to check the normal analysis view.
