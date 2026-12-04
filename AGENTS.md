# Development instructions

## Shared project handoff

For work continued from another session, read the [project handoff journal](https://github.com/falcon-ts50/race-logger-urn/issues/10) and its latest comments. With a GitHub CLI checkout, run `gh issue view 10 --repo falcon-ts50/race-logger-urn --comments` to read the handoff.

When urn asks to pass information to the other agent, append a dated comment with the decision or verified result, the relevant branch/PR or commit, and the next action or open question. Keep earlier entries so simultaneous work stays visible. Keep raw recordings, credentials and personal details out of the journal.

## Branch names and task order

- Start each new task from the current `main` on a branch named `feature/YYYY-MM-DD-NN-short-description`.
- Use the task's start date in `Europe/Moscow` and a zero-padded daily sequence (`01`, `02`, ...). Check existing local/remote branches and pull-request head names before selecting the next number; never reuse an identifier from a deleted branch.
- Keep the shared `feature/` prefix for features, fixes, reviews and maintenance so names sort chronologically together and match the existing CI trigger. Use an ASCII kebab-case description.
- Keep a task's identifier when work continues on a later day. Put the same identifier at the start of its PR title, for example `[2026-12-03-01] Review capture lifecycle`.

## Code and validation

- Java 25, Maven, Spring Boot 4.x, Spring MVC and embedded Tomcat.
- Use Lombok `@RequiredArgsConstructor` for constructor injection and `@Slf4j` for logging. Prefer Java records for immutable value types; keep constructors with validation, transformation or resource ownership explicit. Avoid blanket `@Data`, `@SneakyThrows` and generated accessors for internal mutable state. Keep Lombok compile-time only; use the Spring Boot-managed version and explicit annotation processor configuration.
- Keep simulator-specific binary layouts and Windows API calls outside domain and web layers.
- Native mappings are read-only and owned by the collector platform thread, including open/close.
- Idle session probes own and close their mappings on the monitor platform thread; close the probe before automatic capture handoff. Manual Stop must atomically suspend automation. Treat physics-based session detection as a heuristic, not a validated graphics/session flag.
- Do not copy or translate restricted third-party source code. Independently implement public interface descriptions; document provenance.
- Unknown units, offsets and packet semantics are hypotheses until validated against actual game versions.
- Keep the server on loopback; reject unsafe Host headers and cross-site mutations. Do not expose the server to the network.
- Prefer small reviewable commits and tests for parsing, lifecycle, clock behavior, packet accounting and HTTP behavior.
- Do not commit credentials, recordings or machine-specific paths.
- Do not claim native integration works until tested with the actual game on Windows.
- Preserve the SHA-1/SHA-256 compatible Git checkout in CI.
- Keep the collector nonblocking with respect to CSV writes. Count source packet gaps and queue overflow separately; retain timer mode and latency diagnostics for repeatable experiments. Treat all-zero-frame session detection as a configurable heuristic until authoritative session status is decoded.
- Persist each recording's final diagnostics after CSV/resource close; keep it active until atomic sidecar publication finishes. Metadata failures must be visible and must not silently erase the CSV or final counters.
- Desktop lifetime follows same-origin page WebSockets with a last-page grace period. Do not equate hidden tabs or delayed JavaScript timers/pongs with a closed page. Stop automation and finish recording files before closing the server.
- Manual Start/Stop require the server-side debug setting; hiding buttons is not sufficient. Keep the normal Windows launcher console-free and preserve the separate debug launcher.
- Keep UUID API identities stable while naming public files by local date, persistent daily sequence and safe labels. Reserve numbers independently of label text and never claim an existing unrelated file after a CREATE_NEW collision. Preserve legacy UUID files and the startup reservation mapping for interrupted captures.
- Static car/track metadata is optional and sampled only before capture. Keep its AC-compatible candidate layout isolated, label provenance explicit and manual overrides fixed per recording; do not claim metadata freshness or Rally-version support without actual game validation.
