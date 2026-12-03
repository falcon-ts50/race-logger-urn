# Raw channel probe: scope and interpretation

This diagnostic build prepares a combined baseline and channel-validation experiment.
It does not add a normalized Rally/EVO telemetry schema or a slip detector.

## What is captured

| Page label | Windows mapping | Requested prefix |
|---|---|---:|
| physics | `Local\acpmf_physics` | 800 bytes |
| graphics | `Local\acpmf_graphics` | 1,588 bytes |

The byte counts are bounded candidate prefixes. Successfully mapping them does not
identify the simulator or prove that every byte belongs to a populated field.
The source never probes arbitrary addresses or scans a process's memory.

The existing collector thread opens, reads and closes both read-only views. The
ordinary telemetry CSV still uses the existing 32-byte physics prefix. Diagnostic
snapshots copy their bytes into independently owned heap arrays before enqueueing
them to the writer; no native segment crosses the thread boundary.

Each page has its own monotonic read-start and read-finish timestamps. The CSV stores
these as nanoseconds relative to the primary recording's monotonic start. They are
not Unix timestamps; the probe JSON provides the adjacent UTC start anchor. Do not
equate physics and graphics packet IDs to align the pages.
The two pages are sampled sequentially and are not an atomic pair. The nullable
reference_packet_id is only the latest consistent primary-prefix observation at
that poll; it does not imply a matching newly written primary CSV row. Raw probing
continues at its bounded cadence when physics is frozen but graphics still changes,
until the main recorder's normal session/stale boundary.

The first four bytes are interpreted only as a **candidate little-endian packet
counter**. A snapshot is marked packet-stable when the value before the copy, the
value inside the copied bytes and the value after the copy all agree. There is no
retry loop. This is a useful diagnostic hint, not proof of an atomic simulator
snapshot: the producer's publication protocol is not established by this check.
Unstable copies retain their raw bytes and status for investigation.

One page failing to open does not discard the other. The page description retains
the requested size and the native error. An absent mapping, a rejected mapping
size and a permission error must not be presented as legitimate all-zero telemetry.
Mappings are opened once per recording; unavailable pages are retried on the next
recording. There is no fallback to another binary layout.

Static memory is not dumped by this probe. Existing optional track/car metadata
continues to use its separately bounded prefix. Enter the game build and scenario
in the measurement harness so the result can be interpreted later.

## How to interpret a real capture

The physics dump is intended to investigate world velocity, body acceleration,
orientation, local velocity, tyre pressure, temperature and per-wheel slip
candidates. The graphics dump is intended to investigate session state and the
player-coordinate layout. No values are converted to degrees, Celsius, bar,
percent slip or grip at this stage.

A useful control capture contains:

1. Stationary engine idle and steering in both directions.
2. Straight acceleration, then braking.
3. Left and right corners with a reasonably steady speed.
4. A recognisable slide, if convenient.
5. A pause and a session restart.

Record approximate event times or separate the manoeuvres with short steady
sections. A constant zero value is not, by itself, evidence that the game does not
support that channel. Check the physical event that should make it change.

The default diagnostic cadence is deliberately lower than the main physics
recording cadence. It is suitable for initial channel, scale and axis checks.
Do not use it to certify high-frequency tyre-slip timing or to claim the cost of a
future full-rate advanced recorder. Assess the probe's sampling interval, dropped
snapshots and main capture diagnostics alongside process CPU and memory.

Only one AC-compatible simulator should be running during the experiment. Shared
mapping names alone do not distinguish Rally from the original AC or ACC. EVO
uses a different adapter and is outside this diagnostic capture.

## Provenance and limits

The implementation is original; no third-party reader implementation was copied.

- The [published AC shared-memory interface](https://labs.assettocorsa.jp/documents/reference/shared_memory)
  describes the mapping names, packet-counter position and families of physics and
  graphics fields. This is an AC reference, not a current Rally compatibility claim.
- The [Live Telemetry Evo author's Rally investigation](https://github.com/albertowd/live-telemetry-evo/blob/develop/MEMORY.md#5-ac-rally)
  reports 800-byte physics and 1,588-byte graphics blocks from that author's game
  probe. These observations informed the bounded read sizes; they still require
  validation against the user's installed Rally build.
- Microsoft's [MapViewOfFile documentation](https://learn.microsoft.com/en-us/windows/win32/api/memoryapi/nf-memoryapi-mapviewoffile)
  specifies read-only mapping access and requires the requested view to fit the
  mapping object. Native mapping errors are retained rather than bypassed.

Synthetic-memory tests cover exact owned copies, bounded lengths and packet
mismatches. Windows tests use uniquely named page-file-backed mappings to exercise
read/close ownership and cleanup. These tests do not establish actual-game channel
semantics, game compatibility or measured performance.
