# Development instructions

- Java 25, Maven, Spring Boot 4.x, Spring MVC and embedded Tomcat.
- Keep simulator-specific binary layouts and Windows API calls outside domain and web layers.
- Native mappings are read-only and owned by the collector platform thread, including open/close.
- Do not copy or translate restricted third-party source code. Independently implement public interface descriptions; document provenance.
- Unknown units, offsets and packet semantics are hypotheses until validated against actual game versions.
- Keep the server on loopback; reject unsafe Host headers and cross-site mutations. Do not expose the server to the network.
- Prefer small reviewable commits and tests for parsing, lifecycle, clock behavior, packet accounting and HTTP behavior.
- Do not commit credentials, recordings or machine-specific paths.
- Do not claim native integration works until tested with the actual game on Windows.
- Preserve the SHA-1/SHA-256 compatible Git checkout in CI.
