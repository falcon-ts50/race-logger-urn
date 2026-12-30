# Steering data in 1.0.2

Both games retain the primary `steering_raw` channel. The separate `steeringDegrees` analysis series contains tuples of recording seconds, signed degrees from centre and segment number. The drawing of the front wheels remains schematic.

## Replay on long recordings

- **EVO degrees.** The server keeps the first reading, each change and the last reading in a continuous span. The dashboard shows the most recent reading at or before the cursor within that span, including on backward seeks. It never advances to the next angle early. Gaps and the end of the span stop the hold.
- **Normalized input in both games.** The dashboard linearly interpolates between real samples. During reduction, the server tracks which slopes from the last retained point fit the intermediate samples within 0.001 of normalized input (0.1 percentage point). When a new endpoint falls outside that range, it retains the preceding sample and starts a new line. The same input drives percentage, wheel drawing and estimated angles.
- **Limits.** Both channels check continuity on every CSV row. Each has a separate budget of 147,456 points plus 72,000 released over the duration of the recording. This covers an hour of 60 changes per second. Extremely dense or noisy streams can temporarily revert to periodic sampling until the budget recovers. The interpolation tolerance applies during adaptive sampling. Each series has a hard ceiling of 245,760 points including segment boundaries.

Reduction only affects the analysis response. Recording and ZIP formats are unchanged. Reopening an existing run rebuilds the series from the CSV.

## EVO

The [publisher's page guide](https://steamcommunity.com/sharedfiles/filedetails/?id=3707421508) describes graphics and physics as separate pages. The candidate field is a signed 32-bit integer at byte 156 of the graphics page, immediately before `current_km`. References include the [RaceIQ layout](https://github.com/SpeedHQ/RaceIQ/blob/08024f3/packages/capture-formats/src/ac-evo/structs.ts), [public field declarations](https://github.com/dSyncro/acevo-shared-memory/blob/9d54c2f/src/bindings/source/wrapper.hpp) and [live-telemetry-evo implementation](https://github.com/albertowd/live-telemetry-evo/blob/develop/src/live_telemetry_evo/sources/ac_evo.py).

New captures append `evo_steer_degrees` to the previous 45 columns. Empty means unavailable. Zero denotes centre. Ignore a foreign or ambiguous multiplayer HUD and implausible readings beyond ±1440°. A repeated graphics packet expires after 250 ms. Suppress a recording-wide zero channel if the normalized command moved beyond 2%. Missing samples and long gaps break the series. These checks are heuristics. Verify the sign, scale and centre again after game updates.

## Rally

On Windows the optional profile source is `%LOCALAPPDATA%\acr\Saved\SaveGames\PlayerDataSaveSlot.sav`. Capture reads at most 16 KiB before the first sample. It uses the [GVAS envelope description](https://github.com/Zelbrad/AssettoLauncher/blob/main/README.md) and the [DISettings field layout](https://github.com/VictorLab75/AssettoCorsaRally-Launcher/blob/02cd108d6ee13766bc01879bf20310934db0cce2/src/AcrLauncher.Core/InputSaves.cs#L113-L131). The variable-length options contain two co-driver identifiers, a flag and a 120-byte controller block. A recognized save needs a consistent payload size, one matching block, valid flags and finite values. A missing, changing or unrecognized file leaves the range unset. No game files are modified.

[FFB Doctor's profile measurements](https://ffbdoctor.com/blog/where-ac-evo-and-ac-rally-keep-their-ffb-settings) indicate that the stored lock is half the total rotation. The logger accepts whole full ranges of 80–4000° and stores `metadata.simulatorSteering` with `rangeDegrees` and `softLock`. Analysis uses the recording's own values, including after ZIP import. It never consults the viewer's profile. The range is the game setting. A car-specific soft stop, a nonlinear response or a different device calibration may change the relationship to the physical wheel.

## Fallback and validation

If the HUD angle is unavailable, the viewer can estimate the angle as `steering_raw × rangeDegrees / 2`. A valid local override for this recording takes priority over the saved Rally range. A missing range or missing input leaves the estimate blank. The override stays in the browser.

The Windows package tests use synthetic game pages and a temporary synthetic save. Use the [replay check](RELEASE-1.0.2.md) for this patch and the [in-game check](RELEASE-1.0.1.md) when validating a new simulator build.
