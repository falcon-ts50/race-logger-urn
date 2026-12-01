# Development instructions

- Java 25, Maven; use the standard Foreign Function & Memory API for native interop.
- Keep simulator-specific binary layouts and Windows API calls outside the domain and future web layer.
- Do not copy or translate restricted third-party source code. Independently implement public interface descriptions; document provenance and validate layouts on real game versions.
- Treat unknown units, offsets and packet semantics as hypotheses until verified.
- Keep native mappings read-only. Never create a game mapping or inject code into a game process.
- Avoid Spring, persistence frameworks, and frontend dependencies in the initial PoC. Add them only after the collector has been validated.
- Prefer small reviewable commits and tests for parsing, lifecycle, clock behavior and packet accounting.
- Never commit recordings, credentials, personal metadata or machine-specific paths.
- Do not claim a native integration works until it has been tested with the actual game on Windows.
