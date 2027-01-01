# Assetto Corsa EVO

## First drive

1. Extract the entire Windows x64 build and start `RaceLogger.exe`. Keep its dashboard open, then enter an EVO practice session. The dashboard shows **Assetto Corsa EVO** once the logger detects the session. If the logger is already open after a Rally run, leave it running.
2. Note the EVO build, car, circuit and ABS setting. Under the recording name settings you can enter the car before starting. The logger tries to read the circuit from EVO's optional static page.
3. In practice, drive a straight at a steady speed, lift off, brake progressively, accelerate again and make one firm stop. Note the approximate time of each brake application. Keep your usual ABS setting for this run.
4. Return to the menu and wait for the completed recording to appear. Open it in the history. Move the time slider through both braking events. Compare the speed and brake trace with the signed RPM shown for each wheel.
5. To validate a game build, keep the main CSV and matching `-diagnostics.json` from `%USERPROFILE%\RaceLogger\recordings` with the details from steps 2 and 3. If capture fails, note whether the dashboard detected the game or started a recording and keep the log from `%USERPROFILE%\RaceLogger\logs`.

## Первый заезд

1. Распакуй весь Windows-архив, запусти `RaceLogger.exe` и начни тренировку в EVO. Когда логгер обнаружит заезд, в шапке появится **Assetto Corsa EVO**. Если программа уже открыта после Rally, оставь её работать. Вкладку можно свернуть.
2. Запиши версию EVO, машину, трассу и настройку ABS. До начала заезда машину можно указать в настройках имени записи. Название трассы логгер пытается прочитать из статической страницы EVO.
3. В тренировке на прямой подержи постоянную скорость, отпусти газ, плавно нажми тормоз. Снова разгонись и затормози интенсивнее до остановки. Запомни примерное время обоих торможений. Для первого прогона подойдёт привычная настройка ABS.
4. Вернись в меню и дождись записи в истории. Передвинь ползунок времени к обоим торможениям. Сопоставь скорость и нажатие тормоза с оборотами каждого колеса.
5. Для проверки сохрани основной CSV и одноимённый `-diagnostics.json` из `%USERPROFILE%\RaceLogger\recordings`, а также данные из пунктов 2 и 3. Если запись не появилась, отметь, успела ли панель обнаружить игру и включить запись. Журнал лежит в `%USERPROFILE%\RaceLogger\logs`.

## Telemetry contract

The EVO profile opens Windows shared memory read-only. Physics supplies the packet ID, pedals, gear, engine RPM, steering input, speed and wheel angular speeds. Graphics supplies the live-session status. The static track label is optional. The four `evo_wheel_*_rad_s` columns in the main CSV are in front-left, front-right, rear-left, rear-right order. The dashboard converts radians per second to signed wheel RPM using `ω × 60 / (2π)`. A missing measurement appears as a dash.

This first EVO reader supports speed, pedals and wheel RPM in offline analysis. Route geometry, tyre temperature, pressure, body slip, G-force and calibrated wheel-lock detection need additional EVO channels or calibration. The Windows package smoke test uses synthetic game pages. Confirmation of field units, wheel order and capture behaviour on a particular EVO build requires a drive in that build.

Профиль EVO читает общую память Windows. В основном CSV сохраняются в том числе четыре угловые скорости в рад/с. Панель переводит их в об/мин с сохранением знака. Для EVO пока доступны скорость, педали и обороты колёс. Траектория, температура и давление шин, перегрузки, угол скольжения и достоверный индикатор блокировки требуют дополнительных каналов или калибровки. Для интерпретации торможения важны скорость автомобиля и состояние ABS.

Earlier EVO builds wrote to `~/RaceLogger/evo/recordings`. Those runs appear automatically alongside Rally and new EVO recordings in **Recording history**. The CSV header identifies the recorded format, including when you open an archived folder.

## Interface references

- [EVO shared-memory page names and structures, 505 Games on Steam](https://steamcommunity.com/sharedfiles/filedetails/?id=3707421508)
- [Physics field offsets and units, live-telemetry-evo](https://github.com/albertowd/live-telemetry-evo/blob/develop/docs/SHARED_MEMORY.md)
- [EVO graphics status and static-page declarations, acevo-shared-memory](https://github.com/dSyncro/acevo-shared-memory/blob/master/src/bindings/source/wrapper.hpp)

## Diagnostic EVO build (December 2026)

The experimental EVO recording profile appends 19 diagnostic columns to the original 13-column EVO CSV (32 columns total). Existing 13-column EVO files remain readable. The extra columns include graphics packet ID, graphics status, completed lap count, current and last lap times (milliseconds), track distance and normalized position, car location, pit flags, ABS activation and configured level, lap validity, three native acceleration components (in g), and three candidate slot-zero coordinates.

Older builds used the first element of the coordinate array for `evo_candidate_slot0_*`. It can belong to a different driver. The current reader and the compatibility rules for those columns are described below.

The capture still ends on non-LIVE graphics status, including PAUSE. Preserve the accompanying diagnostics JSON and application log, and record wall-clock timestamps when opening settings, pausing, teleporting and driving into pit lane. The status column only covers accepted LIVE frames; it is not a transition event journal. The 333 Hz physics polling does not imply graphics updates at 333 Hz.

For the next test drive: use two complete laps, a progressive and a firm ABS-5 stop, menu return to pits, and a separate pit return by driving. Export the original CSV and diagnostics together. This experiment is distinct from the fixed-v0.1.2 Rally A/B/A measurements.

## EVO analysis and multi-fragment sessions (December 9, 2026)

The user supplied `recordings.zip` from EVO 0.9.1: four diagnostic 32-column recordings on Imola with 259,289 total frames. The original source files are private and **must not be committed to this public repository**. The report and machine-specific data are documented in the private `race-logger-urn-notes` repository.

- 001 (16.13 s), 002 (20.84 s): stationary pit captures; 003 (536.28 s): out lap and two complete laps; 004 (204.65 s): later drive after a menu-return teleport.
- The physical captures have gaps of 17.29, 7.17 and 5.53 seconds. An inferred group may identify adjacent recordings with matching simulator/source/track and a short gap. This is **not** a confirmed native game-session ID and must **not** join the time axes or draw the teleport as a road segment.
- Measured graphics updates were approximately 60 Hz within the 333 Hz primary polling. New EVO analysis consumes a graphics position only when its graphics packet ID changes and detects discontinuities.
- For single-player Imola, `slot0_x/z` agrees with speed and odometer (speed correlation 0.978/0.984). It is **not yet validated** for multiplayer or switching camera/player slot.
- Normalized progress wraps near 1→0 at ~202.57, ~314.22, ~423.65 seconds in 003. Two complete lap times are 111,648 and 109,425 ms. A partial pit lap must not enter the fastest-lap ranking.
- `evo_acc_gz` is longitudinal acceleration. Positive `evo_acc_gx` means acceleration to the left, which the driver feels as a load to the right. From 1.0.3 onwards the reader preserves this sign in `lateralFeltRight` for both the trajectory and instruments. The sign was checked against changes of direction in recorded EVO positions. The display rejects implausible spikes such as −56.5 g and leaves the raw CSV unchanged.
- The configured ABS level was 5 and `evo_abs_active` was high in 5,808 recorded frames, ~17.4 s. The detailed ABS chart remains a follow-up feature; wheel-angle and lock-up classification are not validated.
- The source car model is read from the LIVE graphics page at candidate offset 3086, while the track is from static offset 136. The old December 9 CSV manifests contain track = Imola and **no car name**; the reader cannot reconstruct a missing model from those CSV bytes. New captures should show both labels if the game's LIVE graphics model is available. The file names/reservations are immutable, so old manifests must never be silently rewritten.

**Visual scope:** choose a lap above the map; the map renders only that lap (avoids 20 overlapping passes). Switching laps seeks the nearest recorded normalized position on the new lap. If a lap has missing coordinates, preserve an empty state; never interpolate across an end-of-segment or teleport. The history labels probable multi-file group membership while each CSV/UUID/diagnostics remains individually downloadable.

### Current implementation limits

The analysis implements an initial normalized-position lap detector and sparse position/G reader with a bounded index. The group is inferred by a short time gap on the same recorded track; it is **not** an authoritative session binding. End-of-capture statuses outside LIVE are still not written, so transitions need a future event journal. Do not equate any current "complete" flag with race-rule validation without testing lap-counter and pit-flag variants.


## EVO tyre channels and driver-aid indicators — 9 Dec 2026

The original 9 Dec Imola recordings use a **32-column EVO_DIAGNOSTIC CSV**. They contain wheel RPM and the graphics `evo_abs_active` flag, but not tyre pressure, temperature or TC. The logger did not read the full EVO physics page: older versions mapped only the 120-byte prefix. Blank tyre fields in those recordings are expected and cannot be inferred retroactively.

### New capture contract

The tyre update introduced the **45-column EVO_EXTENDED CSV**, while old 13-column EVO and 32-column EVO_DIAGNOSTIC files remain readable. The 13 appended fields are:

- `evo_tyre_pressure_{fl,fr,rl,rr}_psi`: physics tyre pressure, candidate offsets 88–100 bytes, PSI.
- `evo_tyre_core_{fl,fr,rl,rr}_c`: physics tyre carcass/core temperature, candidate offsets 152–164 bytes, °C.
- `evo_slip_ratio_{fl,fr,rl,rr}`: raw slip ratio, candidate offsets 640–652 bytes, **raw units**, not yet a calibrated percentage/threshold.
- `evo_tc_active`: graphics TC intervention flag at byte offset 45, separate from the configured TC level.

The original extended profile used an 800-byte physics view and a 3944-byte graphics view. The v0.6 public SharedFileOut.h interface (2026-03-31) and [RaceIQ v0.24.1 EVO structures](https://github.com/SpeedHQ/RaceIQ/blob/v0.24.1/packages/capture-formats/src/ac-evo/structs.ts) describe the prefix. The implementation independently reads the memory layout.

A tyre sensor is shown only when its float is finite and physically plausible; all-zero arrays are missing data, **not** 0 °C or 0 psi. Pressure and core units are provisional until compared to the game's HUD/setup. A full-span 45-column CSV preserves all raw numeric readings; view-level plausibility checks do not modify source data.

### What the right-hand panel actually means

For EVO, the former **Body slip** card becomes **Braking & traction**:

- While braking, show whether the game's ABS intervention flag is set, or that no intervention was observed in the sampled moment.
- During acceleration, show the game's TC intervention flag when present. Old 32-column recordings have ABS but no TC flag: show **unavailable**, not TC inactive.
- During coasting or for missing/stale samples, the widget is neutral/unavailable.
- Optional max absolute *raw* slip ratio is displayed without claiming a unit or an optimal threshold.

Neither ABS intervention nor TC intervention proves that the driver used excessive pedal input. A neutral state does not establish optimal braking or no wheelspin; that assessment needs calibrated wheel slip, speed, grip context, vehicle dynamics and a per-corner reference lap.

The map overview reads **Circuit overview / Вся трасса** for EVO but keeps **Stage overview / Весь спецучасток** for Rally. Existing Rally slip, tyre and temperature behavior stays unchanged.

### Validation needed

1. Reopen the **existing** 32-column EVO Imola CSV: G, map and lap selection continue to work; right panel shows ABS evidence but correctly marks missing TC and tyre data.
2. With the new recorder, make a short EVO run; verify realistic pressure/core temperatures and TC flags against in-game widgets. Validate version **0.9.1** separately from newer EVO versions; as of Dec 9 the game had a new 0.10 update, and compatibility must not be inferred automatically.
3. Ensure original CSV headers 9/13/32 and new 45 columns remain distinguishable; run cross-platform tests and Windows portable smoke tests.
4. Only then consider a calibrated excess-braking/wheelspin detector. Avoid presenting a colour-coded driving judgement from unvalidated slip ratio thresholds.


### One physical CSV across EVO menus (December 9, 2026)

EVO capture no longer finalizes the CSV merely because graphics reports OFF, REPLAY or PAUSE.
These statuses suspend capture temporarily: the same recording UUID, CSV file, and elapsed
clock are retained. The recorder writes no synthetic frames while suspended and waits for
a return to LIVE, polling every 100 ms. Upon resumption it inserts an explicit diagnostics
discontinuity and resets the packet watchdog; the actual elapsed gap remains in the CSV
timestamps, so the trajectory reader must not connect the car across a teleport.

Terminal conditions remain explicit Stop/application shutdown, capture failure, one-hour
recording limit, missing LIVE packet for 5 seconds *while LIVE*, unknown graphics status,
or 30 minutes continuously outside LIVE. This safety timeout is not the definition of a lap
or game session; it prevents leaving a CSV inaccessible indefinitely when the user has left
the game in the menu without closing Race Logger.

The historical four Dec 9 test files remain four separate immutable recordings, grouped
as a probable session in the history. **Only new captures use the one-file behavior.**
During a suspended capture the history/analysis cannot read the still-open CSV; to inspect
the run immediately, close the Race Logger app gracefully after finishing the test.


## Steering wheel angle in v1.0.1

The 46-column `EVO_STEERING` format adds `evo_steer_degrees` after `evo_tc_active`.
The original 13-, 32- and 45-column schemas are still accepted. See [field sources and validation](STEERING.md)
and the [short test](RELEASE-1.0.1.md). A direct value has priority over the optional estimate.

## Manual estimate introduced in v1.0.0

For EVO and Rally the dashboard can estimate steering wheel rotation from centre as
`steering_raw × lock_to_lock_degrees / 2` for linear input. The optional range is
stored in the browser per recording and is excluded from exported files.
The analysis series samples steering independently of pedal activity, preserving gaps.
It does not measure physical road-wheel angles or infer a steering ratio.

## Steering display and historical group presentation (9 Dec 2026)

- EVO `steering_raw` (the shared-physics `steerAngle` input) is recorded in existing
  13-, 32- and future extended-column CSV files. Analysis now passes through finite
  values in the normalized **[-1, 1]** range. The tyre widget shows steering **input %**
  and rotates front-wheel illustrations proportionally (visual gain ±28° for ±100%).
  **This is not a measured road-wheel steering angle in degrees.** Do not use the
  illustration to derive actual steering geometry.
- Missing/non-finite/out-of-range input remains unavailable (dash), not zero.
  Rally steering handling and original CSV bytes remain unchanged.
- Historical recording groups are inferred using nearby timestamps, simulator,
  track and car. 13-column EVO files can be grouped with 32-/45-column EVO files
  even though they have no positional graphics. The heading is now a neutral
  “Recording group · N segments” rather than claiming an authoritative game session.
  Separate CSV clocks, UUIDs and files remain independent. New menu-continuous
  capture work is tracked independently in PR #36.


## Game exit versus a menu pause

The integrated test build retains one CSV through OFF/REPLAY/PAUSE screens for up
to 30 minutes. These graphics flags do **not** prove that the game process is
still running: a Windows mapping remains readable while the logger holds it.
The exit fix binds the source to the `AssettoCorsaEVO.exe` process present when
opening its pages and checks that original process at most twice a second.
Confirmed exit takes precedence over frozen OFF, PAUSE and LIVE bytes; the normal
capture finalizer drains the CSV, releases mappings and writes diagnostics with
`SESSION_ENDED`. A new game process cannot resume the old source.

Executable name reference: SteamDB's 0.9.1 file-change listing
<https://steamdb.info/patchnotes/24989348/>. Detection uses an exact,
case-insensitive executable basename, not directory/substrings or Steam itself.
If process identity is inaccessible or ambiguous, the logger warns at capture
start and retains the existing telemetry watchdogs (including the 30-minute menu
limit), rather than treating missing information as a confirmed exit.

Regression coverage: Windows packaged-app smoke uses a harmless process renamed
with the game executable basename, retains synthetic mappings after it exits,
and requires completed diagnostics/history without restarting the logger. It also
freezes both packet counters during a six-second pause before resuming the same
CSV. This is native Windows API/packaging coverage, not an actual EVO game test.

User check for the test ZIP: drive, open settings for more than five seconds,
resume (same recording), exit EVO completely (recording completes in a few
seconds), then reopen EVO (new recording). Keep the previous ZIP and recordings.

## Player coordinates and the start line

The graphics view can include 60 coordinate triples at byte 3124 and a matching
table of 16-byte car IDs at 3940. The collector requests 4900 bytes and falls back
to the older 3944-byte view. It matches both words of the player's ID on each
read. If the ID table is unavailable, the first slot is usable only with no
evidence of another car. A missing or ambiguous match yields zero XYZ. A foreign
camera focus sets `evo_npos` to -1 to exclude its timing. Physics is still saved.
The existing CSV headers, including `evo_candidate_slot0_*`, remain unchanged.

The layout is experimental. Field definitions were checked against
[dSyncro's public layout](https://github.com/dSyncro/acevo-shared-memory/blob/9d54c2fea714e407e0bd3b8f8192a733b2df900f/src/bindings/source/wrapper.hpp)
and [RaceIQ's offset descriptions](https://github.com/SpeedHQ/RaceIQ/blob/08024f36451b99ab138b0c697a30c7bcb453b616/packages/capture-formats/src/ac-evo/structs.ts).
Confirm slot selection in a live multi-car session on Windows.

The overview uses one observed start/finish location from a complete lap,
preferring a valid one. Pit-box wraps and stationary crossings cannot start laps.
Resetting the lap count to zero and clearing the previous time re-arms detection
of the out-lap. A teleport still breaks the route.

For saved recordings the reader compares each map step to distance integrated
from player speed. A cumulative absolute error over 20% (20 m minimum tolerance)
marks the section as unreliable. For a complete lap only, normalized progress
can give an approximate position along a continuous valid lap from the same
file. Progress must cover the lap and agree with the reference length and
player speed within 10% cumulative error. The map names that reference lap.
This estimate cannot recover the driver's racing line. Without sufficient
evidence, the position is left blank. Original CSV files are never rewritten.

## EVO finish timing: before *or* after position wrap (11 Dec 2026)

The 11 Dec 2026 single-file Imola capture (Audi RS 6 Avant, 437,063
samples, EVO_EXTENDED 45 columns) showed nine continuous `npos` wraps but
only eight increments of `completed_laps`. The first wrap completed the
out-lap without a counter increment and `last_lap_ms` remained zero.

Unlike the earlier Spa 017 recording, where the counter reset was delayed by
70–165 ms **after** the coordinate wrap, Imola increments the counter/timer
**before** the wrap (typically 15–19 ms, up to 132 ms). A detector requiring
an *after*-wrap counter increment would incorrectly display all laps on one
map, without a lap selector.

The lap reader now supports either ordering. It holds a bounded recent counter
update, accepts an already-counted wrap with a short current-lap timer, or
waits for a post-wrap counter update as before. The first count-zero
out-lap still ends at a continuous finish wrap with a new small timer,
but is always marked **partial / not ranked**. Coordinate teleports must
still be rejected by the displacement guard, and pit passages cannot be
promoted to validated completed laps.

A synthetic regression covers a count-zero out-lap, a counter increment
20 ms before a wrap, and a delayed increment 120 ms after a wrap; the
boundary is anchored to the position wrap rather than the delayed counter.
Raw user recordings are not part of this public repository.

### Delayed clock reset on the out-lap

EVO can keep both `completed_laps` and `last_lap_ms` at zero and reset the clock
several frames after the first finish crossing. The reader waits up to 750 ms
for a nonnegative near-start clock. A pit entry, teleport or graphics gap
cancels this confirmation. The out-lap ends at the original crossing and stays
partial. The following lap still requires a counter increment and a reported
lap time. This also applies when reopening existing recordings.

## Finishing an EVO recording without closing Race Logger (11 Dec 2026)

A real Ford Mustang GT3 / Spa-Francorchamps recording from the 11 Dec ZIP contained
997,721 valid 45-column frames (zero CSV queue drops). Its final accepted LIVE
sample was **40.46 seconds before** finalization, and its diagnostics show
`terminationReason=APPLICATION_SHUTDOWN`. The user had to stop the server.
The uploaded ZIP includes the recording files and diagnostics but **no application
logs or independent proof that the EVO process itself exited**.

This limitation is not solved simply by watching `AssettoCorsaEVO.exe`: returning
from a drive to the **main menu** may keep that process alive, while Windows
read-only mappings can retain the final game-state bytes after the producer exits.
Without a game-provided authoritative session identifier, a short menu visit
must remain distinguishable from the end of an outing by policy or explicit action.

**New finishing policy:**

- EVO `graphics.status=0` (OFF) or `1` (REPLAY) is `MENU`: up to **120 seconds**
  in this state keeps the **same CSV**. Returning to LIVE before the grace period
  continues the capture and introduces a discontinuity. A sustained MENU state
  completes the CSV with a clear `SESSION_ENDED` diagnostic.
- `graphics.status=3` (PAUSE) retains its **30-minute** fallback, because a
  normal in-session pause should not split the file after a short break.
- An unambiguous original EVO process exit still takes precedence and ends the
  recording immediately. If its identity cannot be retrieved, the MENU deadline
  is a bounded fallback, not proof of actual game exit.
- A visible **Finish current recording** / **Завершить текущую запись** control in
  the normal recording dashboard finalizes the current CSV and diagnostics
  **without shutting down Race Logger**. It pauses automatic detection to avoid
  immediately creating another CSV from the same still-LIVE memory mapping.
  To arm the next drive, choose **Enable automatic recording** again.
- Do not infer completion from low vehicle speed or `inPitBox`; those are valid
  states in an active lap/session. The system never writes synthetic menu frames.

The 120-second threshold is a conservative fallback motivated by the captured
**38.68-second** menu return on Spa; it is not an authoritative simulator event
or a guarantee that longer setup visits will stay within the same CSV.
If the intended outing is over, the explicit finish control avoids this timeout.

**Regression checks:** deterministic tests for both grace periods, normal-mode
API access/conflict/shutdown, UI handling of out-of-order status requests and
automatic recording remaining paused until manually re-enabled.

For investigation of subsequent failures, include both
`%USERPROFILE%\\RaceLogger\\logs\\race-logger.log` and the matching
`-diagnostics.json`, along with the time and whether the **game process closed**
or only the **drive returned to the game's menu**.
