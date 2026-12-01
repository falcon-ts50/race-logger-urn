# Roadmap

1. **PoC:** read physics prefix on Windows, record CSV, validate field mapping, timing and packet counters.
2. **Collector:** versioned simulator schemas, graphics coordinates, static session metadata, independent streams, auto-connect/reconnect, bounded buffer, robust session writer and replay tests.
3. **Local server:** session management, REST, downsampled live data, CSV/ZIP exports, explicit recording controls.
4. **Analysis:** distance alignment, track map, synchronized plots, time delta and braking/acceleration comparisons.
5. **Distribution:** Windows portable ZIP with bundled runtime, launcher, CI builds; later installer and tray integration.

Do not infer a 333 Hz capture guarantee from a nominal game update rate. Measure actual observed rate, missing IDs, polling jitter, frame consistency and CPU impact.
