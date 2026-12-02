# Development instructions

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
