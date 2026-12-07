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
