# Roadmap

## Existing foundation

Java 25 / Spring Boot 4 MVC, Windows FFM capture, asynchronous primary CSV output,
high-resolution polling diagnostics, automatic recording, readable filenames and history,
console-free Chrome launch, browser-owned desktop lifetime and debug-only manual controls.
Real Rally capture has exercised approximately 333 Hz; further compatibility claims require
captures from the target game version.

## Approved analysis work

The dashboard has two automatic modes: the existing light recording screen while preparing,
capturing or finalizing a run, and analysis after the recording has closed. Analysis initially
opens the latest completed recording and allows choosing another from history. A new recording
cancels analysis work and takes priority. Shared page-lifetime connections remain active in both modes.

1. **Combined baseline and channel investigation (stages 0 + 1).** The opt-in measurement build
   provides baseline/channels profiles, a 1 Hz process sampler and bounded 50 Hz raw physics/graphics
   probing. The Rally 0.7 controls support the offline trace, display handedness, body orientation and
   signed load directions. Absolute scaling, per-wheel assignments and tyre-slip classification
   still need independent validation.
   See [measurement instructions](MEASUREMENT.md) and [raw probe contract](PROBE-CHANNELS.md).
2. **Extended Rally recording schema.** The standard launcher saves compact, timestamped channel data beside the primary CSV. The remaining acceptance step is a Baseline/Standard comparison during a real drive on the target Windows machine.
3. **Recording/analysis lifecycle.** Server-authoritative mode switching, cancellation through
   the complete analysis pipeline, late-result rejection and correct finalization boundaries.
4. **Bounded analysis reader/API.** Stream files, limit cache bytes, serve overview/detail levels,
   preserve peaks/events, and handle missing/old/interrupted data explicitly.
5. **Synchronized main dashboard.** World-position trace, speed, G–G, pedals and common cursor.
   Longitudinal G colours the trace (backward red, near-zero green, forward blue); signed lateral
   G offsets a ribbon to the corresponding side of the body-relative lateral axis. Position
   remains the ribbon's reference edge. Do not connect telemetry gaps or teleports.
   The current overview shows this layout with a common time cursor.
6. **Tyres and slip.** Show verified per-wheel channels and schematic steering where necessary.
   Separate measured values from event classification. Slip is an independent hatched overlay,
   independently of lateral G. The current Rally cockpit displays candidate wheel readings and
   an experimental body-slip angle, wheel RPM and per-wheel under-rotation candidates during straight braking. Per-wheel assignments and actual brake lock require labeled simulator validation.
7. **EVO adapter.** Independently validate memory layout, timing, units, axes and supported channels,
   then feed the same recording and analysis contract.
8. **Windows acceptance and prerelease.** Repeat capture/performance comparisons, long recordings,
   repeated mode switches, cancellation during analysis and graceful desktop shutdown.

Each implementation step should remain reviewable and independently buildable. Performance
checks accompany channel/storage/lifecycle changes; the final stage consolidates the full
packaged-user scenario. SQLite, a binary format, lap comparison, installer/tray work and any
alternative frontend framework remain later decisions driven by measured needs.
