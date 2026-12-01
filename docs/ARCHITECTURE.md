# Architecture

## Goal
A local desktop-style application: one Windows launcher starts a loopback-only HTTP server and opens a browser UI. The runtime is shipped with the application; users should not need Java, Node.js or a database server.

## Initial milestone
Use Java 25 FFM to open the existing Windows named mapping, decode a small candidate physics prefix and write CSV. A finite manual run minimizes lifecycle complexity. No Spring yet.

## Target
Simulator adapters -> collector -> bounded SPSC queue -> recording writer / live stream -> analysis API -> browser UI.

Use separate time axes for physics, graphics and static metadata; correlate by monotonic capture timestamps, do not assume common packet IDs. Preserve raw units and simulator/schema versions. Detect resets, stale mappings and overruns; expose loss diagnostics. A packet ID before/after a read is a best-effort consistency check, not an atomic snapshot guarantee.

Use a dedicated platform thread and benchmark polling under game load. Move disk writes off the polling thread after validation. Keep the queue bounded and document its drop policy. Replay recorded fixtures for deterministic tests.

Future stack: Spring Boot with embedded Tomcat, static bundled frontend, loopback-only binding, SQLite metadata and versioned binary recordings with CSV export. Package Windows x64 via jpackage. Do not expose telemetry over the network by default.

## Interface provenance
Candidate prefix based on the published AC interface description: https://labs.assettocorsa.jp/documents/reference/shared_memory . Rally compatibility is unverified. ACR Telemetry documentation describes the target recorder behavior: https://github.com/decnet100/acr_telemetry . Its implementation is not copied. License for this repository remains to be selected by the owner.
