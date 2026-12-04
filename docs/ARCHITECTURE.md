# Architecture

Java 25 / Spring Boot 4.2 modular monolith, one Maven module. Domain records and source ports are Java-only. Infrastructure implements Windows shared memory and CSV storage; application service owns the capture lifecycle; web controllers expose the local HTTP API.

A dedicated platform thread owns the native mapping and polling timer and closes them on the same thread. AUTO selects Windows high-resolution one-shot waitable timer on Windows, Java park otherwise. The wait is relative (default 500 us), not a fixed-rate schedule. The native timer is armed with zero tolerable delay, then awaited with a finite timeout. No process-wide timer resolution change.

The collector enqueues immutable frame/timestamp pairs into a fixed-capacity SPSC ring (default 8192). The volatile producer and consumer indices establish publication and slot reuse; on overflow drop the newest frame and count it. A separate writer platform thread owns CSV writes, drains pending frames at completion and flushes/closes the file before COMPLETED. Writer errors propagate to the collector. While recording, written counts are eventually consistent; final counts are stable after join. They are buffered writes, not disk durability guarantees. A failed flush marks the run FAILED.

A synchronized lifecycle guards start/stop and volatile immutable snapshots transfer diagnostics to HTTP threads at roughly 20 Hz. Capture elapsed time excludes final queue drain. Gap estimates count source packet-ID gaps separately from queue drops and large ID discontinuities. Wait/read/write/sample-interval timing uses bounded 100-us histograms (overflow at 100 ms), measured mean/max and approximate percentile upper bounds. Write timings cover buffered CSV writes, not fsync or final flush. Latest-run diagnostics remain in memory; every created CSV also gets a versioned immutable JSON sidecar after CSV/native resources close. The sidecar includes timestamps, trigger, termination reason, settings and final counters. Same-directory atomic rename prevents publishing partial JSON; metadata failure makes the run FAILED. The active-session guard remains held until metadata publication completes.

Automatic session detection uses a separate idle platform thread. It opens, reads and closes its own read-only mapping on that thread; it never transfers a confined mapping to the recording thread. The idle monitor evaluates the Rally and EVO sources independently. It closes its probes before handing the confirmed game to the recorder. The collector opens that game’s source and uses its CSV format and auxiliary channels for the entire recording. When packet IDs stop changing for two seconds, the monitor releases the old mapping and reconnects. A missing game is an expected waiting state, not a failed recording or an empty CSV. See [Windows shared mapping lifetime](https://learn.microsoft.com/en-us/windows/win32/memory/sharing-files-and-memory).

The Rally start detector requires at least three active observations spanning the configured delay (default 300 ms) with advancing packet IDs; idle probing defaults to 100 ms. Activity means finite physics values with rpm > 0 or speed > 0.5 km/h. Duplicates, inconsistent or inactive frames and large/backward ID discontinuities reset the debounce; normal unsigned ID wrap is accepted. This detects a loaded active session, including stationary engine idle, rather than a precise race-start event. Replay exclusion and authoritative session boundaries need validated graphics metadata.

Automatic capture inherits the probe's confirmed activity when constructing its end detector. If the game disappears while opening the capture source, `TelemetryUnavailableException` produces a recoverable completion without a CSV. That catch is scoped to source acquisition; timer/read/write/cleanup errors still fail capture. Idle probing also retries only the typed unavailable exception. Manual acquisition failure remains visible as FAILED.

The Windows adapter classifies only `OpenFileMappingW` error 2 (`ERROR_FILE_NOT_FOUND`) as temporary absence. Other failures retain their operation and numeric Win32 code. `Linker.Option.captureCallState("GetLastError")` saves the error at the native call boundary; a later standalone call could observe overwritten runtime state. See [Java captureCallState](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Linker.Option.html) and [OpenFileMappingW](https://learn.microsoft.com/en-us/windows/win32/api/memoryapi/nf-memoryapi-openfilemappingw).

Manual controls and the automatic handoff share one lifecycle lock, with a generation token invalidating pending detections after Stop or disable. Manual Start/Stop pause automation. Disabling automation alone leaves capture running. Capture completion is observed regardless of how the run started: session-end/stale-source completion rearms automatic probing; failure or time limit pauses it. An explicit enable after a terminal result allows a retry. The setting is in-memory; startup properties set the next launch's default.

Rally session end detection uses an experimental configurable heuristic: after any observed activity as defined above, five seconds of observed all-zero frames triggers completion. This includes exiting an idling countdown before driving. A nonzero resumption must span resume-confirmation-millis (default 300 ms), contain at least three advancing packets, and avoid gaps longer than that confirmation duration before clearing the pending zero period. Brief nonzero glitches preserve the previous deadline; no end decision is made on a nonzero frame. It is not authoritative graphics/session status. Disable via zero-frame-timeout-seconds=0. Pauses that freeze packets for five seconds can split a game session; rapid restarts with no detectable inactive gap can stay in the same file.

Browser startup runs after ApplicationReadyEvent and uses the actual bound HTTP port. The packaged launcher opts into opening Google Chrome: configured executable first, then standard Windows per-user/machine installation directories. ProcessBuilder receives separate path and URL arguments without a command shell. Failure falls back to Desktop browsing or a logged manual URL and does not stop capture. No browser installation or default-browser changes are made.

The normal Windows launcher uses jpackage's GUI subsystem with no console. A separate debug launcher uses the console subsystem and opts into manual controls. Both enable desktop lifetime; standalone JAR/server mode leaves that opt-in off. Rotated application logs replace the normal console output.

Each dashboard page owns a native same-origin WebSocket. A synchronized registry counts connection IDs and uses monotonic deadlines: 120 seconds for the first page after application readiness, 10 seconds after the final page disconnects. Reconnecting cancels the last-page deadline. Switching to the game or hiding a tab does not disconnect it. The frontend closes on pagehide and reconnects on pageshow, including back/forward-cache restoration. Protocol pings do not depend on page timers, and delayed pongs do not expire pages after computer sleep. See [Spring WebSocket origins](https://docs.spring.io/spring-framework/reference/web/websocket/server.html) and [MDN pagehide](https://developer.mozilla.org/en-US/docs/Web/API/Window/pagehide_event).

Application exit is idempotent and asynchronous: claim shutdown, reject new recording commands, notify connected pages, acknowledge the HTTP command, then suspend auto detection and stop/drain capture. The server context closes only after the recording's active guard is released, including sidecar publication. A blocked filesystem can delay process exit; it is not forcefully terminated at the cost of the recording. Explicit Exit affects all connected pages. Manual recording controls are guarded on the server by the debug setting, independently of UI visibility.

WinAPI references: [CreateWaitableTimerExW](https://learn.microsoft.com/en-us/windows/win32/api/synchapi/nf-synchapi-createwaitabletimerexw), [SetWaitableTimerEx](https://learn.microsoft.com/en-us/windows/win32/api/synchapi/nf-synchapi-setwaitabletimerex), [WaitForSingleObject](https://learn.microsoft.com/en-us/windows/win32/api/synchapi/nf-synchapi-waitforsingleobject).

The candidate 32-byte physics prefix is based on the published AC interface description: https://labs.assettocorsa.jp/documents/reference/shared_memory . Initial Rally capture produced plausible data for the prefix, but exact units and broader compatibility remain unverified. ACR Telemetry documentation describes the target recorder behavior: https://github.com/decnet100/acr_telemetry . Its implementation is not copied.

Optional recording names use a separate independently implemented 200-byte AC static prefix: two version fields of 15 UTF-16LE code units, two 32-bit integers, `carModel[33]` at byte 68 and `track[33]` at byte 134. The widths follow [Microsoft C++ types](https://learn.microsoft.com/en-us/cpp/cpp/data-type-ranges) and the published AC field order. This remains a candidate Rally ABI. The collector opens, reads and closes the static mapping once before capture; no metadata work is added to the per-frame read/write path. Two bounded snapshots must match, strings must terminate within their fields and decode correctly, and the header must be plausible. Empty headers are permitted because fields may be unpopulated. Stability does not prove that the simulator refreshed names for the current stage. Missing/invalid data becomes unknown; explicit user overrides are snapshotted at recording request time and have per-field provenance.

Public filenames are local date, daily sequence and sanitized track/car labels; UUID remains the API identity. `.sessions/YYYY-MM-DD_NNN.json` first reserves a daily number with CREATE_NEW, independently of labels. The store then exclusively creates the public CSV and atomically publishes its UUID/name descriptor before writing any header or telemetry. A collision consumes the empty reservation and advances without claiming or modifying an existing file. A crash before descriptor publication can leave only an empty unindexed CSV; once telemetry can be written, the mapping is already published. Counter recovery scans reservations plus existing readable filenames, including interrupted reservations. Complete immutable descriptors are cached; incomplete reservations remain discoverable on refresh. Legacy UUID files are discovered without rewriting. Keep the internal metadata directory with backups.

Diagnostics schema 2 embeds the recording-file descriptor, including raw labels and their simulator/user/unknown origins. Schema 1 reads without that optional descriptor. The detailed history endpoint returns human filenames; downloads keep stable UUID routes and send UTF-8 Content-Disposition filenames.

Loopback-only Tomcat, Host validation, same-origin WebSockets, frame embedding denial and a custom mutation header mitigate cross-site browser requests. Not a network service or a security boundary against local processes. CSV/sidecar export accepts UUIDs only and rejects symbolic links. Files may be partial; a successfully published sidecar records the capture result but does not promise fsync-level durability.

By default the Rally adapter samples additional physics and graphics fields at a target of 50 Hz until the primary capture ends. The main CSV retains its original schema and cadence. The collector owns both read-only mappings and timestamps the pages separately on the primary monotonic clock. The bounded auxiliary writer serializes selected channels into `*-channels.csv`. Its companion JSON identifies the recording, page availability and final counters. Unavailable pages leave their instruments empty. If the source fails after capture has started, a successfully drained compact file can be read up to its last sample. Its summary records the PARTIAL state and reason. A writer or finalization failure leaves the primary recording independently available. The original raw Channels profile writes bounded Base64 page snapshots for investigating other fields. Baseline disables both auxiliary formats. See the [measurement guide](MEASUREMENT.md).

The Windows measurement harness samples only its PID-verified RaceLogger process, once per
second, and stores raw process CPU time-derived utilization, working set/private bytes and
capture counters. Browser/game load is outside that measurement. It uses the same packaged
application for all three profiles and never kills the recorder.

The local analysis view reads finalized recordings on demand and returns a bounded overview.
`RecordingLibrary` discovers the configured writer root, the default recordings root, the legacy EVO output root, and one level
of standard measurement runs. A guarded local POST can register another existing folder for the
application session. These stores are used only for reads; the injected writer store is never replaced.
Canonical directory deduplication and opaque directory-derived source IDs qualify the stable recording
UUIDs, so copies in different folders cannot redirect each other's analysis or downloads. Files stay
in place with their manifests and sidecars. Discovery is capped at 256 runs with a visible warning;
additional local folders are capped at 32. No arbitrary disk recursion or uploaded file execution occurs.
The original current-output API remains available. New library links carry a source identifier, not
an arbitrary filesystem path, and retain active-recording and finalized-sidecar guards.
Main CSV timestamps align speed and pedals with both compact and legacy raw channel data on the
recording's monotonic clock. A missing channel file leaves the speed and pedal traces available.
Discontinuities split the trace within the recording. A new capture takes priority over analysis.
The Rally top-down view projects +X to screen-left and +Z to screen-up, with uniform scale and
the same projection for the trace and time cursor. Inverting only Z mirrors the driving directions.
This handedness is checked against the Rally 0.7 calibration annotated by the driver: first right,
then left. The previous projection rendered the first bend counterclockwise (about 125 degrees)
and the second clockwise (about 91 degrees); the corrected projection restores their directions.
This establishes display handedness for that capture, not geographic north or an EVO axis contract.
Stored coordinates retain their original axes. The overview appends optional steering to primary
rows and optional body-relative load, heading, horizontal world velocity and slip to trajectory rows. Physics instruments have
their own timestamped series so wheel values remain available even without a usable position.

Trajectory rows also carry accumulated horizontal distance in metres. The reader sums X/Z
displacements between consecutive valid positions in the same segment before downsampling.
The distance increases in reverse, stays constant at a standstill and excludes the gap at a reset.
The time cursor distinguishes multiple visits to one place and times spent at the same distance.

The full-route overview provides context for a local camera with a fixed horizontal span of
50, 100 or 200 metres. Both views keep the same orientation. The reference car uses a 4.5 m
length and 2 m width in the local projection. Detailed trajectory reads use seek positions
and decoder state saved during the overview scan so the local geometry uses the same origin,
segment boundaries and distance as the full route. The server keeps seek indexes for the two
most recently used recordings. Each detail response covers a ten-second cursor interval,
with up to ten seconds of surrounding samples on either side. Starting a recording cancels
analysis reads.

The pedal plot traces the continuous pass containing the selected time. Its limits are the nearest
rectangle crossings in each direction along the recorded sequence, or the ends of the current
position segment. The client interpolates entry and exit times at the edges. The detailed primary
CSV samples use the same recording clock. The chart holds its time axis during a drag and
recomputes it on release. The global time slider and speed overview retain the full run.

The body-forward unit vector in raw X/Z is (−sin heading, cos heading). A comparison against the
world and local horizontal velocity vectors in the Rally recording supports this convention even in
reverse. The raw longitudinal acceleration channel is positive under acceleration, so felt load
points rearward on the rose. The lateral channel is positive for felt load to the driver's right.
Both views use these same channels. Each ribbon cross-section starts on the measured line and
ends on the corresponding side of the vehicle. An unavailable heading suppresses the ribbon.
The cursor can still mark a measured position. Measured world velocity supplies the direction of
travel independently of body heading, including in reverse.

The experimental slip reading is the acute angle between the horizontal local velocity and the
longitudinal body axis, atan2(|local X|, |local Z|). The absolute components handle reverse.
Only observations with horizontal speed of at least 5 m/s qualify. The plotted hatching threshold
of 8° is a display choice. A tyre can lock while the car still travels straight.

Wheel pressures and core temperatures are candidate four-channel arrays. The UI assumes psi and
Kelvin (displayed as °C), with FL, FR, RL, RR order. The temperature colour scale and pressure
bars span their respective recorded ranges. No optimal operating range has been calibrated. Front-wheel rotation is a
schematic projection of the normalized steering input.

Wheel RPM and braking assessments use the native physics samples of the requested time window. The overview scan estimates four effective rolling radii from up to 4,096 coasting observations. The compact reader joins the nearest primary controls within 10 ms using sparse seek offsets and two adjacent native rows. A raw physics snapshot already has the controls for that instant. The client selects a nearby physics measurement for the cursor and clears the wheel readings when it crosses a data gap. The event thresholds and validation procedure are in the [wheel analysis guide](WHEEL-SLIP.md).
