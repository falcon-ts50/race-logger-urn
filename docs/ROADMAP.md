# Roadmap

1. Java 25 FFM reader and CI (initial implementation merged; first real capture successful).
2. Spring Boot server, local recording controls, CSV history/export, basic HTML dashboard, packaged launcher.
3. Improve polling with native high-resolution timer, asynchronous CSV pipeline and detailed diagnostics; Chrome launcher and initial physics-based automatic recording. Repeat real-game validation of rate, packet loss, session transitions, field units and CPU impact.
4. Background desktop launcher, browser-owned lifetime, debug-only manual controls, persisted per-session diagnostics and debounced end detection (implemented; validate new transitions on Windows/game).
5. Versioned simulator schemas, graphics coordinates, static session metadata, authoritative automatic connect/session detection and replay adapter.
6. SQLite metadata, binary recordings, live-telemetry WebSocket, React/TypeScript and ECharts.
7. Distance alignment, track map, comparison, time delta, braking analysis.
8. Installer, tray integration and release automation.
