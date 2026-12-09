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

**Important:** `evo_candidate_slot0_*` is the first entry in EVO's car coordinate array, **not yet a verified player-car position** in multiclass/multiplayer sessions. Do not treat it as the definitive trajectory until cross-checked against the driven car. Acceleration axes and signs are also uncalibrated. The extended CSV is diagnostic input for upcoming analysis and does not yet enable the map or G-G widget.

The capture still ends on non-LIVE graphics status, including PAUSE. Preserve the accompanying diagnostics JSON and application log, and record wall-clock timestamps when opening settings, pausing, teleporting and driving into pit lane. The status column only covers accepted LIVE frames; it is not a transition event journal. The 333 Hz physics polling does not imply graphics updates at 333 Hz.

For the next test drive: use two complete laps, a progressive and a firm ABS-5 stop, menu return to pits, and a separate pit return by driving. Export the original CSV and diagnostics together. This experiment is distinct from the fixed-v0.1.2 Rally A/B/A measurements.

## EVO analysis and multi-fragment sessions (December 9, 2026)

The user supplied `recordings.zip` from EVO 0.9.1: four diagnostic 32-column recordings on Imola with 259,289 total frames. The original source files are private and **must not be committed to this public repository**. The report and machine-specific data are documented in the private `race-logger-urn-notes` repository.

- 001 (16.13 s), 002 (20.84 s): stationary pit captures; 003 (536.28 s): out lap and two complete laps; 004 (204.65 s): later drive after a menu-return teleport.
- The physical captures have gaps of 17.29, 7.17 and 5.53 seconds. An inferred group may identify adjacent recordings with matching simulator/source/track and a short gap. This is **not** a confirmed native game-session ID and must **not** join the time axes or draw the teleport as a road segment.
- Measured graphics updates were approximately 60 Hz within the 333 Hz primary polling. New EVO analysis consumes a graphics position only when its graphics packet ID changes and detects discontinuities.
- For single-player Imola, `slot0_x/z` agrees with speed and odometer (speed correlation 0.978/0.984). It is **not yet validated** for multiplayer or switching camera/player slot.
- Normalized progress wraps near 1→0 at ~202.57, ~314.22, ~423.65 seconds in 003. Two complete lap times are 111,648 and 109,425 ms. A partial pit lap must not enter the fastest-lap ranking.
- `acc_gz` is longitudinal acceleration; `acc_gx` represents lateral acceleration with sign to be calibrated. Single-frame spikes such as -56.5 g are rejected from the visual load indicators; the raw CSV remains unchanged. Temperature, pressure and calibrated slip values are still unavailable.
- The configured ABS level was 5 and `evo_abs_active` was high in 5,808 recorded frames, ~17.4 s. The detailed ABS chart remains a follow-up feature; wheel-angle and lock-up classification are not validated.
- The source car model is read from the LIVE graphics page at candidate offset 3086, while the track is from static offset 136. The old December 9 CSV manifests contain track = Imola and **no car name**; the reader cannot reconstruct a missing model from those CSV bytes. New captures should show both labels if the game's LIVE graphics model is available. The file names/reservations are immutable, so old manifests must never be silently rewritten.

**Visual scope:** choose a lap above the map; the map renders only that lap (avoids 20 overlapping passes). Switching laps seeks the nearest recorded normalized position on the new lap. If a lap has missing coordinates, preserve an empty state; never interpolate across an end-of-segment or teleport. The history labels probable multi-file group membership while each CSV/UUID/diagnostics remains individually downloadable.

### Current implementation limits

The analysis implements an initial normalized-position lap detector and sparse position/G reader with a bounded index. The group is inferred by a short time gap on the same recorded track; it is **not** an authoritative session binding. End-of-capture statuses outside LIVE are still not written, so transitions need a future event journal. Do not equate any current "complete" flag with race-rule validation without testing lap-counter and pit-flag variants.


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
