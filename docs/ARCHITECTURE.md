# Architecture

Java 25 / Spring Boot 4.2 modular monolith, one Maven module. Domain records and source ports are Java-only. Infrastructure implements Windows shared memory and CSV storage; application service owns the capture lifecycle; web controllers expose the local HTTP API.

A dedicated platform thread owns the native mapping and polling timer and closes them on the same thread. AUTO selects Windows high-resolution one-shot waitable timer on Windows, Java park otherwise. The wait is relative (default 500 us), not a fixed-rate schedule. The native timer is armed with zero tolerable delay, then awaited with a finite timeout. No process-wide timer resolution change.

The collector enqueues immutable frame/timestamp pairs into a fixed-capacity SPSC ring (default 8192). The volatile producer and consumer indices establish publication and slot reuse; on overflow drop the newest frame and count it. A separate writer platform thread owns CSV writes, drains pending frames at completion and flushes/closes the file before COMPLETED. Writer errors propagate to the collector. While recording, written counts are eventually consistent; final counts are stable after join. They are buffered writes, not disk durability guarantees. A failed flush marks the run FAILED.

A synchronized lifecycle guards start/stop and volatile immutable snapshots transfer diagnostics to HTTP threads at roughly 20 Hz. Capture elapsed time excludes final queue drain. Gap estimates count source packet-ID gaps separately from queue drops and large ID discontinuities. Wait/read/write/sample-interval timing uses bounded 100-us histograms (overflow at 100 ms), measured mean/max and approximate percentile upper bounds. Write timings cover buffered CSV writes, not fsync or final flush. Diagnostics are available for the latest run in memory and downloadable as JSON.

Session end detection is an experimental configurable heuristic: only after observed speed > 5 km/h, five seconds of observed all-zero frames triggers completion. A nonzero frame resets the zero run. It is not authoritative graphics/session status. Disable via zero-frame-timeout-seconds=0.

WinAPI references: [CreateWaitableTimerExW](https://learn.microsoft.com/en-us/windows/win32/api/synchapi/nf-synchapi-createwaitabletimerexw), [SetWaitableTimerEx](https://learn.microsoft.com/en-us/windows/win32/api/synchapi/nf-synchapi-setwaitabletimerex), [WaitForSingleObject](https://learn.microsoft.com/en-us/windows/win32/api/synchapi/nf-synchapi-waitforsingleobject).

The candidate 32-byte physics prefix is based on the published AC interface description: https://labs.assettocorsa.jp/documents/reference/shared_memory . Initial Rally capture produced plausible data for the prefix, but exact units and broader compatibility remain unverified. ACR Telemetry documentation describes the target recorder behavior: https://github.com/decnet100/acr_telemetry . Its implementation is not copied.

Loopback-only Tomcat, Host validation and a custom mutation header mitigate cross-site browser requests. Not a network service or a security boundary against local processes. CSV files are named by UUID and export accepts UUIDs only. Files may be partial; no durable completion metadata yet.

Future: simulator adapters -> collector -> bounded queue -> binary recording writer / downsampled WebSocket -> analysis API -> bundled browser UI. Independent physics/graphics/static time axes; correlate by capture timestamps, not packet IDs. Verify real sampling rate and record packet gaps and schema versions. SQLite metadata and React/ECharts are deferred until the initial pipeline is validated.
