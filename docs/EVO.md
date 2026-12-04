# Assetto Corsa EVO

## First drive

1. Extract the complete Windows x64 build containing `RaceLoggerEvo.exe`. Exit any running Race Logger window using **Exit application**, then start `RaceLoggerEvo.exe`. Check for **Assetto Corsa EVO** in the dashboard header. Keep the tab open while driving.
2. Note the EVO build, car, circuit and ABS setting. Under the recording name settings you can enter the car before starting. The logger tries to read the circuit from EVO's optional static page.
3. In practice, drive a straight at a steady speed, lift off, brake progressively, accelerate again and make one firm stop. Note the approximate time of each brake application. Keep your usual ABS setting for this run.
4. Return to the menu and wait for the completed recording to appear. Open it in the history. Move the time slider through both braking events. Compare the speed and brake trace with the signed RPM shown for each wheel.
5. To validate a game build, keep the main CSV and matching `-diagnostics.json` from `%USERPROFILE%\RaceLogger\evo\recordings` with the details from steps 2 and 3. If capture fails, note whether the dashboard detected the game or started a recording and keep the log from `%USERPROFILE%\RaceLogger\logs`.

## Первый заезд

1. Распакуй весь Windows-архив, в котором есть `RaceLoggerEvo.exe`. Если уже открыт Race Logger, нажми **Выйти из приложения**, дождись завершения и запусти `RaceLoggerEvo.exe`. В шапке должно появиться **Assetto Corsa EVO**. Вкладку можно свернуть.
2. Запиши версию EVO, машину, трассу и настройку ABS. До начала заезда машину можно указать в настройках имени записи. Название трассы логгер пытается прочитать из статической страницы EVO.
3. В тренировке на прямой подержи постоянную скорость, отпусти газ, плавно нажми тормоз. Снова разгонись и затормози интенсивнее до остановки. Запомни примерное время обоих торможений. Для первого прогона подойдёт привычная настройка ABS.
4. Вернись в меню и дождись записи в истории. Передвинь ползунок времени к обоим торможениям. Сопоставь скорость и нажатие тормоза с оборотами каждого колеса.
5. Для проверки сохрани основной CSV и одноимённый `-diagnostics.json` из `%USERPROFILE%\RaceLogger\evo\recordings`, а также данные из пунктов 2 и 3. Если запись не появилась, отметь, успела ли панель обнаружить игру и включить запись. Журнал лежит в `%USERPROFILE%\RaceLogger\logs`.

## Telemetry contract

The EVO profile opens Windows shared memory read-only. Physics supplies the packet ID, pedals, gear, engine RPM, steering input, speed and wheel angular speeds. Graphics supplies the live-session status. The static track label is optional. The four `evo_wheel_*_rad_s` columns in the main CSV are in front-left, front-right, rear-left, rear-right order. The dashboard converts radians per second to signed wheel RPM using `ω × 60 / (2π)`. A missing measurement appears as a dash.

This first EVO reader supports speed, pedals and wheel RPM in offline analysis. Route geometry, tyre temperature, pressure, body slip, G-force and calibrated wheel-lock detection need additional EVO channels or calibration. The Windows package smoke test uses synthetic game pages. Confirmation of field units, wheel order and capture behaviour on a particular EVO build requires a drive in that build.

Профиль EVO читает общую память Windows. В основном CSV сохраняются в том числе четыре угловые скорости в рад/с. Панель переводит их в об/мин с сохранением знака. Для EVO пока доступны скорость, педали и обороты колёс. Траектория, температура и давление шин, перегрузки, угол скольжения и достоверный индикатор блокировки требуют дополнительных каналов или калибровки. Для интерпретации торможения важны скорость автомобиля и состояние ABS.

The default `RaceLogger.exe` captures Rally. Both launchers use the same local port, so run one at a time. With Java 25 you can also pass `--spring.profiles.active=evo` after the Spring Boot JAR filename. The dashboard language and theme controls work in both profiles.

## Interface references

- [EVO shared-memory page names and structures, 505 Games on Steam](https://steamcommunity.com/sharedfiles/filedetails/?id=3707421508)
- [Physics field offsets and units, live-telemetry-evo](https://github.com/albertowd/live-telemetry-evo/blob/develop/docs/SHARED_MEMORY.md)
- [EVO graphics status and static-page declarations, acevo-shared-memory](https://github.com/dSyncro/acevo-shared-memory/blob/master/src/bindings/source/wrapper.hpp)
