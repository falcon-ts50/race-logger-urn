# Architecture

Java 25 / Spring Boot 4.2 modular monolith, one Maven module. Domain records and source ports are Java-only. Infrastructure implements Windows shared memory and CSV storage; application service owns the capture lifecycle; web controllers expose the local HTTP API.

A dedicated platform thread owns the native mapping and closes it on the same thread. A synchronized lifecycle guards start/stop and a volatile immutable snapshot transfers diagnostic data to HTTP threads at roughly 20 Hz. The initial writer is synchronous on the collector; bounded SPSC queue and independent storage thread are planned after real-game validation.

The candidate 32-byte physics prefix is based on the published AC interface description: https://labs.assettocorsa.jp/documents/reference/shared_memory . Rally compatibility remains unverified. ACR Telemetry documentation describes the target recorder behavior: https://github.com/decnet100/acr_telemetry . Its implementation is not copied.

Loopback-only Tomcat, Host validation and a custom mutation header mitigate cross-site browser requests. Not a network service or a security boundary against local processes. CSV files are named by UUID and export accepts UUIDs only. Files may be partial; no durable completion metadata yet.

Future: simulator adapters -> collector -> bounded queue -> binary recording writer / downsampled WebSocket -> analysis API -> bundled browser UI. Independent physics/graphics/static time axes; correlate by capture timestamps, not packet IDs. Verify real sampling rate and record packet gaps and schema versions. SQLite metadata and React/ECharts are deferred until the initial pipeline is validated.
