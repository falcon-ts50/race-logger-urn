# race-logger-urn

race-logger-urn records Assetto Corsa Rally and Assetto Corsa EVO telemetry on Windows x64 and saves it as CSV. The local dashboard shows recording status while you drive and opens the latest completed recording for review after capture.

[English](#quick-start-windows-x64) · [Русский](#быстрый-старт-windows-x64)

**v0.1.4:** [изменения, совместимость и известные ограничения / release notes](docs/RELEASE-0.1.4.md).

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/session-analysis-dark.png">
  <img src="docs/images/session-analysis.png" alt="race-logger-urn analysing the Elatia–Zeli stage in Greece, with the trajectory, tyres, pedals, speed, G-force and body slip at 0:51.73">
</picture>

## Шины в истории заездов / Tyres in recording history

При старте записи логгер читает обозначение шин из игры. В EVO передняя и задняя оси могут отличаться. В Rally доступно одно общее поле. Если игра передала только категорию, например Soft, история показывает её как есть. Если названия нет, логгер оставляет поле пустым. При смене шин начни новую запись. Переноси CSV вместе с JSON диагностики.

The starting tyre labels are stored in `recordingFile.metadata.tyres` in the diagnostics JSON. EVO supplies `front` and `rear`, Rally supplies `name`. These optional, experimental graphics fields may report only a category. The logger does not infer a commercial model. In-session changes are not tracked. Keep the diagnostics alongside the CSV.

## Quick start (Windows x64)

1. Open [GitHub Releases](https://github.com/falcon-ts50/race-logger-urn/releases). Under **Assets**, download the ZIP with `Windows-x64` in its name (not **Source code**).
2. Extract **the whole ZIP** into one folder and run `RaceLogger.exe` from that folder. There is no installer, and Java is included.
3. The dashboard opens in your browser. If it does not, open [http://127.0.0.1:8080/](http://127.0.0.1:8080/) yourself.
4. Enter a driving session in Rally or EVO. Race Logger detects the active game and starts recording. When the run ends, open **Recording history** to review it or download its files. New recordings from both games go to `%USERPROFILE%\RaceLogger\recordings` by default.

You can switch back to the game or minimize the browser. Closing the last race-logger-urn tab finishes the recording and exits the app after a short delay.

The small version label in the upper-right header is read from the packaged Maven build metadata (`pom.xml`); it updates automatically when the project version changes. Developer runs without build metadata display `dev`.

The dashboard uses your browser's preferred language where available. Use the language selector in the header to switch between English and Русский. **Auto** follows your system colour scheme. Select **Light** or **Dark** to override it. The browser remembers both settings. To stop the server from the page, choose **Exit application** and wait for the confirmation that you can close the tab.

Leave Race Logger open when switching games. The dashboard identifies the game during capture. **EVO support is experimental** and includes speed, pedals and four wheel angular speeds. [EVO setup and first driving test](docs/EVO.md)

### If Chrome blocks the download

Chrome may block the Windows ZIP containing `RaceLogger.exe`. Press **Ctrl+J** to see the warning for your download. Google lists uncommon or unfamiliar files as one possible reason. The exact trigger for this build is unknown. [Chrome download warnings](https://support.google.com/chrome/answer/6261569?hl=en)

Once you launch race-logger-urn, it looks for saved runs in the default and configured recording folders, measurement run folders, and any local folders you explicitly add. This is how the dashboard builds its recording history. You can review the code and change how your fork finds recordings. [Folder discovery](src/main/java/io/github/falconts50/racelogger/infrastructure/persistence/RecordingLibrary.java) · [CSV listing](src/main/java/io/github/falconts50/racelogger/infrastructure/persistence/CsvRecordingStore.java)

## Быстрый старт (Windows x64)

1. Открой [GitHub Releases](https://github.com/falcon-ts50/race-logger-urn/releases). В разделе **Assets** скачай ZIP с `Windows-x64` в имени (не **Source code**).
2. Распакуй **весь ZIP** в одну папку и запусти из неё `RaceLogger.exe`. Установщика нет, Java уже в архиве.
3. Панель откроется в браузере. Если она не открылась, зайди на [http://127.0.0.1:8080/](http://127.0.0.1:8080/) вручную.
4. Начни заезд в Rally или EVO. Логгер распознает игру и включит запись. После финиша открой **«Историю заездов»** для разбора или скачивания файлов. По умолчанию новые заезды обеих игр сохраняются в `%USERPROFILE%\RaceLogger\recordings`.

Можно переключаться в игру и сворачивать браузер. Если закрыть последнюю вкладку race-logger-urn, программа допишет запись и завершится после небольшой паузы.

Панель подбирает язык по настройкам браузера. В шапке можно переключиться между русским и английским. Режим **Авто** следует системной теме. Рядом можно выбрать **Светлая** или **Тёмная**. Браузер запомнит язык и тему. Чтобы завершить работу кнопкой на странице, нажми **Выйти из приложения** и дождись сообщения, что вкладку можно закрыть.

При переходе из Rally в EVO оставь Race Logger открытым. Во время записи название игры появится в шапке панели. **Поддержка EVO экспериментальная.** Для разбора торможения доступны скорость, педали и угловые скорости четырёх колёс. [Как запустить EVO и проверить первый заезд](docs/EVO.md#первый-заезд)

### Если Chrome блокирует скачивание

Chrome может заблокировать скачивание ZIP-архива с `RaceLogger.exe`. Нажми **Ctrl+J**, чтобы увидеть предупреждение для своей загрузки. По данным Google, одна из возможных причин — редкий или незнакомый файл. Точная причина для этой сборки неизвестна. [Справка Chrome о блокировке загрузок](https://support.google.com/chrome/answer/6261569?hl=ru)

Чтобы показать историю заездов, race-logger-urn после запуска ищет записи в стандартной и настроенной папках записей, в папках измерительных заездов и в локальных папках, которые ты добавил вручную. Можно изучить этот код и изменить правила поиска в своём форке. [Выбор папок](src/main/java/io/github/falconts50/racelogger/infrastructure/persistence/RecordingLibrary.java) · [Поиск записей CSV](src/main/java/io/github/falconts50/racelogger/infrastructure/persistence/CsvRecordingStore.java)

## Phone recordings / Заезды с телефона

**В сборке из этой ветки** открой «История заездов» → «Импорт ZIP с телефона» и выбери исходный ZIP, полученный через «Поделиться ZIP» в [мобильном приложении](https://github.com/falcon-ts50/race-logger-urn-vehicle-node/tree/main/mobile). Распаковка не нужна. Файл остаётся на компьютере в подпапке `mobile` каталога записей. Релиз 0.1.4 вышел до появления этой функции.

Выбери канал и перемещай курсор по графику или общей шкале времени. Траектория появляется при наличии пар координат WGS84. Каналы сохраняют собственную частоту. В местах пропусков отображается прочерк. Тестовые и прерванные записи отмечены в истории. Оси датчиков телефона могут отличаться от осей машины. В ZIP могут быть точные координаты, поэтому перед отправкой проверь получателя.

**In this development build**, use **Recording history → Import phone ZIP** and select the original archive exported by the mobile app. The desktop stores the ZIP locally and lists it alongside simulator runs after restart. Select a channel and scrub the recording time. A route requires matching WGS84 coordinates. Synthetic and interrupted captures are labelled. Native device axes can differ from vehicle axes. The ZIP can include precise location data.

[Mobile format, import limits and verification](docs/MOBILE.md)

## Measurement profiles / Измерение нагрузки и новых каналов

During a Rally run, **RaceLogger.exe** saves the primary CSV and a compact `*-channels.csv` for the dashboard alongside its `*-channels.json` metadata. The default interval for the extra physics and position channels is 20 ms (50 Hz target) for the duration of the recording. Keep these files with the main CSV when moving a run.

При записи Rally рядом с основным CSV сохраняются `*-channels.csv` с данными для приборов и `*-channels.json` с описанием записи. Дополнительные каналы опрашиваются до конца заезда с целевым интервалом 20 мс. При переносе записи сохраняй папку целиком.

| Windows launcher | Captured data / Что записывает |
|---|---|
| **Measure-Baseline.cmd** | Primary CSV only / Только основной CSV |
| **Measure-Standard.cmd** | Same channels as RaceLogger.exe / Штатная запись с каналами дашборда |
| **Measure-Channels.cmd** | Primary CSV and bounded raw page samples / Основной CSV и диагностические снимки страниц |

The compact channel file stores 20 physics values and two position coordinates, with individual page times and validity. It includes all four wheel rotation channels. The raw Channels profile saves bounded page prefixes (800 bytes of physics and 1,588 bytes of graphics) for investigating additional fields.

Штатный режим сохраняет выбранные каналы, в том числе четыре скорости колёс. Для изучения новых полей используй **Measure-Channels.cmd**: он сохраняет снимки фиксированных областей памяти физики и графики. Если поле отсутствует в компактном CSV, извлечь его задним числом можно только при наличии сырых снимков, в которые это поле попало.

Each measurement launcher also records process CPU and memory. Для сравнения нагрузки пройди один спецучасток в режимах **Baseline** и **Standard**. [Measurement guide / Инструкция по измерению](docs/MEASUREMENT.md)

## Review a recording / Разбор заезда

The dashboard opens the latest completed recording. Move the timeline or select a point on the map or pedal chart to inspect the same instant across the instruments. To open an older run, select its row in **Recording history** below the timeline. Runs are grouped by local start date, newest first. The table shows start time, stage, car, duration and available data. Returning to a recording in the same tab restores its time cursor. Speed, throttle, brake and the steering input come from the primary CSV. The extra instruments read the compact channel file or a legacy raw Channels recording. A primary-only recording supports speed and pedals.

The main map follows the car with a fixed orientation. Its width defaults to **100 m**. Choose **50 m** to inspect an apex or **200 m** for a sequence of corners. The reference car measures **4.5 × 2 m** at every zoom level. Click or drag along the full-stage overview to move the viewing window. Use the distance slider or the **−5 m / +5 m** buttons for fine adjustments. With the distance slider focused, the arrow keys step 5 m and Shift + arrow steps 25 m. During a standstill, use the timeline to move between samples at the same position.

The pedal chart shows the current passage through the map window. Its time axis runs from entry to exit and follows zoom, position and window size. The red line shows throttle input and the blue line shows brake input, both on a 0–100% scale. Drag across the chart to inspect the selected interval with the time axis held steady until release. Recordings without position data use the full recording timeline.

The thin reference line follows the measured position from the first observed point. Rearward load under acceleration colours the path red, steady motion green and forward load under braking blue. The ribbon extends on the side of the felt lateral load shown by the G-force plot. Hatching marks a horizontal body slip angle of at least 8° at speeds of 18 km/h or more. This angle describes the direction of travel relative to the car's longitudinal axis. Individual tyre lock-up requires separate evidence.

После сохранения заезда панель открывает последнюю запись. Двигай ползунок или щёлкни по траектории либо графику педалей. Все приборы покажут один момент. Чтобы открыть другой заезд, нажми на строку в **«Истории заездов»** под шкалой времени. Записи сгруппированы по местной дате старта, свежие сверху. В таблице видны время старта, спецучасток, машина, длительность и доступные данные. При возврате к записи в той же вкладке восстанавливается положение курсора. Скорость, газ, тормоз и положение руля берутся из основного CSV. Карта, перегрузки, шины и угол скольжения используют данные из штатной записи или старого профиля **Channels**. Для старого одиночного CSV доступны скорость и педали.

Основная карта следует за машиной и сохраняет ориентацию. По умолчанию окно охватывает **100 м по горизонтали**. Выбери **50 м** для разбора апекса или **200 м** для связки поворотов. Кузов условного автомобиля размером **4,5 × 2 м** масштабируется вместе с трассой. На обзорной карте внизу можно щёлкнуть по другому повороту или перетащить рамку вдоль трассы. Для точного перемещения есть ползунок пройденного пути и кнопки **−5 м / +5 м**. Когда фокус на ползунке пути, стрелки перемещают курсор на 5 м, а Shift со стрелкой — на 25 м. Для разбора остановки пользуйся шкалой времени.

График педалей показывает текущий проезд через видимую область карты — от входа в кадр до выхода. При смене масштаба или положения меняется интервал времени. Красная линия показывает нажатие газа, синяя — тормоза. Шкала обеих педалей — от 0 до 100%. Пока ведёшь курсор по графику с зажатой кнопкой мыши, границы времени остаются на месте. В записях без координат график охватывает весь заезд.

Тонкая линия показывает измеренную траекторию от первой доступной позиции. Красный цвет означает разгон, зелёный — движение с продольной перегрузкой около нуля, синий — замедление. Лента растёт в сторону боковой перегрузки, показанную на розе. Штриховка отмечает угол между продольной осью кузова и направлением движения от 8° при скорости от 18 км/ч. Это ориентир для разбора движения машины. Для определения блокировки отдельного колеса и момента отпускания тормоза нужна отдельная проверка.

The tyre widget shows wheel RPM at the cursor. An amber outline marks sustained under-rotation during eligible straight-line braking. The assessment uses a rolling radius estimated from the same recording. A corner, low speed, light braking or insufficient calibration can leave the assessment unavailable while RPM is still visible.

Под давлением каждой шины отображаются обороты на выбранный момент. Янтарный контур отмечает признаки блокировки этого колеса при торможении по прямой. Для штатной записи и старого профиля Channels обороты вычисляются из сохранённых каналов. В Baseline угловые скорости отсутствуют. [Wheel RPM and braking analysis / Обороты и разбор торможения](docs/WHEEL-SLIP.md).

The front wheel drawing follows the steering command. Tyre colours run from cooler to warmer within the recording, and a blue bar at each wheel shows relative pressure. The displayed temperature and pressure units and FL/FR/RL/RR assignment are provisional for Rally 0.7. Missing samples and gaps have no reading.

**Recording history** brings together both games, recordings in the configured output folder, older EVO recordings in `~/RaceLogger/evo/recordings`, and up to 256 runs under `~/RaceLogger/measurements`. Open a completed run for analysis or download its CSV and available diagnostics from the same row. Interrupted recordings and older CSVs without final diagnostics can still be downloaded.

**«История заездов»** объединяет записи обеих игр, включая старую папку EVO. В строке завершённого заезда доступны разбор, CSV и диагностический JSON, если он есть. Отсюда же можно скачать CSV прерванного заезда или старую запись без диагностики.

Чтобы посмотреть измерительный ZIP, распакуй **весь** запуск, сохранив `recordings`, вложенную
`.sessions` и соседние файлы каналов и JSON. Обычные записи и измерения в стандартных папках появляются
автоматически. Для архива в другом месте вставь полный путь в поле **«Путь к папке записей»**
и нажми **«Открыть папку заезда»**. Можно указать саму `recordings` или содержащую её папку запуска.
Перезапуск и команды PowerShell не нужны. **«Обновить историю»** перечитывает список после распаковки.

This is a local path field, not a browser upload or an operating-system file picker. Additional folders
are read-only library sources, remembered for this application session only (at most 32).
Opening them does **not** redirect new recordings, move files, generate missing diagnostics, or modify
archives. The source directory is displayed for each item; copied UUIDs in different directories remain
separate. Folder selection and analysis wait until capture finishes. Both normal and debug launchers
use the library; debug mode is not required for review. Network/UNC and relative paths are not accepted.

The advanced `--race-logger.recording-directory` setting still changes the actual recording output;
it is not needed just to inspect another folder.

## Windows portable version: advanced usage

`RaceLogger.exe` runs in the background without opening a console. When the server is ready, it tries to open Google Chrome, then falls back to the system browser and logs the dashboard URL.

Control the application from its dashboard. Closing the last connected dashboard page starts a short shutdown grace period, after which the server stops recording, drains the CSV queue and exits. A page refresh or another connected dashboard tab keeps the application running. Other browser tabs do not count as race-logger-urn pages. If no dashboard connects after startup, the unused application exits after the startup timeout.

Logs are saved by default to `%USERPROFILE%\RaceLogger\logs\race-logger.log`, with rotation so they do not grow indefinitely. For startup troubleshooting, run **RaceLoggerDebug.exe** instead. This optional launcher opens a console and enables the dashboard's debug controls; it uses the same recordings, logs and server port. Close an existing instance before switching launchers.

Automatic recording is enabled by default. Launch Race Logger before or during a drive. It monitors both games while idle and records one game per file. It resumes detection after the recording is finalized. You can drive a Rally stage followed by an EVO practice session in the same app instance. The dashboard shows the detection state and lets you enable or disable automation.

When debug controls are enabled, **Stop recording pauses automation**, so it cannot immediately restart the same session. Use **Enable auto recording** to resume detection. **Start recording** starts a manual recording and also pauses automation. Disabling automation by itself leaves any current recording running.

Download CSV and diagnostics JSON from **Recording history**. New files use a readable date/number/track/car name and a matching `-diagnostics.json` sidecar after capture and file closing, so later recordings do not overwrite its diagnostics. Both files default to `~/RaceLogger/recordings`. Older UUID-named CSVs remain downloadable without migration or a required sidecar. A failed or forcibly interrupted recording may leave a partial CSV; consult the sidecar's final state when one exists.

Useful PowerShell overrides:

```powershell
# Manual recording controls, with automation disabled
.\RaceLoggerDebug.exe --race-logger.auto-record.enabled=false
# Open the dashboard manually within the startup timeout
.\RaceLogger.exe --race-logger.open-browser=false
# Custom Chrome installation and HTTP port
.\RaceLogger.exe "--race-logger.chrome-executable=D:\Apps\Google Chrome\Application\chrome.exe" --server.port=8090
```

Browser settings do not install Chrome or change the Windows default browser. Automatic opening is enabled in the packaged executable; for a development JAR, opt in with `--race-logger.open-browser=true`.

Windows CI checks that the normal executable uses the GUI subsystem and the debug executable uses the console subsystem. It starts the packaged application with its bundled runtime, checks the no-page startup timeout, connects two real WebSocket clients, verifies that one remaining page retains the server, and checks graceful exit after the final page closes. To repeat that package smoke test after building the Windows image, run `./packaging/windows/Test-Package.ps1 -ImagePath dist/RaceLogger` in PowerShell.

### Desktop lifetime and debug controls

The dashboard keeps one same-origin WebSocket connection per page. The final connection closing starts a **10-second grace period**; opening or refreshing a page during that interval cancels exit. Switching to the game, minimizing Chrome or keeping the page in the background does not request shutdown. No JavaScript heartbeat or visibility timer determines whether the app should exit. A browser crash also closes its connections.

**Exit application** explicitly closes the whole app, including when another dashboard tab is open. It first suspends automatic detection and stops capture, then waits for CSV drain and final diagnostics before closing the server. If storage is blocked, the process continues waiting for file completion; it does not forcibly kill the writer.

| Setting | Default | Purpose |
|---|---|---|
| `race-logger.desktop.enabled` | `true` in both EXE launchers; `false` for a plain JAR | Tie process lifetime to dashboard connections |
| `race-logger.desktop.close-grace-seconds` | `10` | Last-page reconnect/refresh grace, 1..300 seconds |
| `race-logger.desktop.startup-timeout-seconds` | `120` | Exit if no page connects after readiness, 1..600 seconds |
| `race-logger.debug-controls` | `false`; `true` in RaceLoggerDebug.exe | Show and authorize manual Start/Stop |

The debug switch is a local development mode, not a separate administrator account. Manual recording endpoints return 404 when it is off. To keep the server running without any browser page, use `--race-logger.desktop.enabled=false`. To enable manual controls without a console, use `--race-logger.debug-controls=true` with RaceLogger.exe.

## Recording file names

New recordings use `YYYY-MM-DD_NNN_track_car.csv`, for example:

```text
2026-12-03_001_Stage-1_Test-Car.csv
2026-12-03_001_Stage-1_Test-Car-diagnostics.json
2026-12-03_002_Stage-1_Test-Car.csv
```

The date is the recording request's date in the computer's local time zone. The daily number has at least three digits, continues after application restarts, and resets for a new date. Numbers may have gaps after failed or interrupted file creation; an already reserved number is not reused. Unicode letters and numbers are retained, separators and Windows-forbidden characters become hyphens, and long components are bounded. Names and downloads use the same basename. The history shows readable names with the newest recordings first.

Track and car labels are read once before capture from the optional AC-compatible static-memory prefix. Rally may leave either label empty, and these fields can contain internal IDs rather than localized display names. Missing, invalid or unstable names become `unknown-track` or `unknown-car`; metadata failure does not stop physics recording. This is a candidate interface, not a verified Rally-version metadata contract. See the [published AC fields](https://labs.assettocorsa.jp/documents/reference/shared_memory).

The dashboard's **Recording names** section accepts optional track/car overrides. **Apply to next recordings** takes effect for recordings requested after that action. A blank field uses simulator metadata. Overrides are explicit user labels, apply only to the current app instance, and reset when the app restarts; they do not rename an active or older recording. Per-field origins (`SIMULATOR`, `USER`, `UNKNOWN`) and raw labels are saved with the recording.

UUIDs remain stable internal/API identities. The storage folder contains an internal `.sessions` directory that reserves daily numbers and maps those identities to readable files before telemetry is written. Keep the whole recording directory when backing it up or moving it. Existing UUID-named files are still listed and exported under their original names.

## Automatic session detection

The Rally detector uses a physics-based heuristic. It requires at least three observations of advancing packet IDs, sustained for at least 300 ms, with `rpm > 0` or `speed_kmh > 0.5`. Idle probing runs every 100 ms; actual start latency also includes scheduling and opening the recorder. A stationary countdown with a running engine qualifies. A frozen packet, inconsistent read, non-finite field or packet discontinuity resets confirmation. Existing active sessions can be detected when the app launches.

The recorder finishes after five seconds without new packets or a five-second all-zero period after prior active telemetry, then resumes waiting. Brief nonzero glitches no longer reset that period: resumption must contain advancing packets sustained for 300 ms (configurable). A nonzero frame never itself triggers the end decision; if activity continues, the zero period is cancelled, and if it quickly returns to zero the original deadline remains. An aborted countdown can therefore finish without the car ever moving. A recording failure or the one-hour recording limit pauses automatic recording until you explicitly enable it again.

EVO also checks the game’s session status and requires LIVE telemetry. A confirmed session keeps its game, CSV layout and channels until capture finishes. If both games qualify in the same detection cycle, EVO takes priority because it reports an explicit LIVE state.

If the game disappears between session detection and capture opening, automatic mode returns to waiting without creating a CSV. Confirmed activity also carries across that handoff, so exiting to zero telemetry before the collector's first read still arms the end timeout. An unavailable source is distinguished from unexpected native, timer and storage errors, which pause automation.

There is no validated Rally graphics/session flag yet: replays or other AC-compatible telemetry may also qualify, short restarts without a detectable inactive period may remain in one CSV, and a pause that freezes packets for over five seconds can split a session into multiple files. Please validate these transitions on your game version.

Settings: `--race-logger.auto-record.enabled` (default true), `--race-logger.auto-record.poll-interval-millis` (20..1000, default 100), and `--race-logger.auto-record.start-delay-millis` (100..5000, default 300). The UI switch changes the current app instance only; use the startup property to change the next launch.

## Development
JDK 25 and Maven 3.9+:
```sh
mvn clean verify
node --test "src/test/js/*.test.mjs"
java --enable-native-access=ALL-UNNAMED -jar target/race-logger-0.1.0-SNAPSHOT.jar
```
Open http://127.0.0.1:8080/. Linux can start the server and inspect/export files, but native capture is Windows x64 only. Use --server.port=8090 to change the port and --race-logger.recording-directory=/your/path to change storage.

### Branch naming

New task branches use `feature/YYYY-MM-DD-NN-short-description`, for example `feature/2026-12-03-01-code-review`. The date is the task's start date in Moscow time; `NN` is its zero-padded sequence for that day. Features, fixes and maintenance share this prefix, so alphabetical ordering also shows the order in which tasks started. A task keeps its identifier across later days, and the PR title begins with the same identifier. See [development instructions](AGENTS.md).

## Capture timing experiment

On Windows the default AUTO mode uses a native high-resolution one-shot waitable timer via FFM. The requested relative delay is 500 microseconds; actual polling rate depends on overhead and scheduling. CSV writes run on a separate platform thread with an 8192-slot SPSC queue. A full queue drops the newest sample and counts it separately from source packet gaps. Stop drains the queue and closes the file.

Compare timer modes by restarting the app from PowerShell with Spring Boot command-line properties:

```powershell
.\RaceLogger.exe --race-logger.capture.timer=JAVA_PARK
```

For the high-resolution run, close the previous server, then:

```powershell
.\RaceLogger.exe --race-logger.capture.timer=WINDOWS_HIGH_RES
```

Other settings: `--race-logger.capture.poll-interval-micros` (100..10000, default 500), `--race-logger.capture.queue-capacity` (power of two, 2..65536, default 8192), `--race-logger.capture.zero-frame-timeout-seconds` (0..60, default 5; 0 disables the experimental end detection), and `--race-logger.capture.resume-confirmation-millis` (20..5000, default 300). AUTO on Windows fails visibly if the native timer cannot be opened, rather than silently changing the timing experiment. On Linux, AUTO chooses JAVA_PARK.

The UI and diagnostics JSON expose requested delay, actual wait/read/sample interval/write timings, observed capture rate, estimated source gaps, writer count, queue drops and peak occupancy. Compare the same game settings and similar driving duration. See [validation](docs/VALIDATION.md).

## API

| Endpoint | Behavior |
|---|---|
| `GET /api/status` | Recording and automatic-detection state, live diagnostics |
| `GET /api/telemetry/live` | Latest frame during capture |
| `GET /api/sessions` | UUIDs of finished CSVs |
| `GET /api/sessions/details` | Readable filenames, dates, sequence, labels and origins, newest first |
| `GET /api/sessions/{id}/export` | CSV download |
| `GET /api/analysis/history` | Dashboard history with completed and download-only entries, per-file actions and discovery warnings |
| `GET /api/analysis/sessions` | Completed simulator recordings sorted by start time. The index includes source, stage, car, duration in seconds and trajectory availability when known |
| `GET /api/sessions/{id}/analysis?source={source}` | Time-aligned overview from a library source; omission keeps the current-output API |
| `GET /api/sessions/{id}/analysis/trajectory?time={seconds}&source={source}` | Local trajectory and native wheel RPM/braking candidates near the recording cursor, with interval bounds and cumulative horizontal distance |
| `GET /api/sessions/{id}/analysis/pedals?from={seconds}&to={seconds}&source={source}` | Primary pedal and speed samples for the selected recording-relative interval |
| `POST /api/library/mobile` | Import one schema 1 ZIP body while idle. Requires `Content-Type: application/zip` and `X-Race-Logger: 1` |
| `GET /api/library/mobile/sessions/{id}/analysis` | Mobile metadata, events, channel definitions and independent observations |
| `GET /api/library/mobile/sessions/{id}/export` | Download the original mobile ZIP |
| `GET /api/library/mobile/sessions/{id}/diagnostics` | Mobile diagnostics JSON |
| `GET /api/library/sessions` | Source-qualified simulator recordings, directory origins, analysis eligibility and discovery warnings |
| `POST /api/library/folders` | Register an existing local folder for read-only review (`{"path":"absolute local path"}`); requires local mutation guard |
| `GET /api/library/{source}/sessions/{id}/export` | Download the CSV from this source, including legacy files |
| `GET /api/library/{source}/sessions/{id}/diagnostics` | Download this source's saved diagnostics when present |
| `GET /api/sessions/{id}/diagnostics` | Persisted JSON download; 404 for older/missing sidecars |
| `GET /api/application` | Desktop/debug settings, connected page count and shutdown state |
| `WS /api/application/presence` | Same-origin page lifetime connection and shutdown notification |
| `POST /api/recording/auto/{true\|false}` | Enable/pause detection; does not stop current capture |
| `GET /api/recording/labels`, `POST /api/recording/labels` | Read/apply optional track/car overrides for future recordings |
| `POST /api/recording/start`, `POST /api/recording/stop` | Manual controls; debug mode only |
| `POST /api/application/shutdown` | Acknowledge graceful application exit with HTTP 202 |
| `POST /api/application/shutdown?wait=true` | Request exit and wait for the recorder's final shutdown result |
| `GET /api/application?wait=true` | Observe the final result of an ongoing shutdown, or get current status if running |

All POST endpoints require `X-Race-Logger: 1`. Recording commands are rejected once shutdown begins. Active CSV/diagnostics exports return 409 until finalization completes. The server binds to loopback by default; keep it local.

Sidecar schema version 2 includes the recording UUID, automatic/manual trigger, requested/start/end UTC timestamps, termination reason, capture settings and final `RecordingStatus` with packet gaps, queue drops and timing summaries. Its `recordingFile` descriptor adds readable filenames, date, daily sequence and labels with their origins. Version 1 remains readable without that descriptor. Sidecars are published by a same-directory atomic rename. Failure to save metadata marks the run FAILED and pauses automation; the existing CSV stays available. A missing sidecar after a crash is not evidence that the CSV is complete.

## Limitations
Real-game captures have exercised automatic start and capture near 333 Hz. The offline cockpit uses candidate Rally 0.7 fields for trajectory, body attitude, loads and tyres. Absolute G scale, tyre units, wheel slip classification and EVO support require separate validation. Recording stops after five seconds without changed packets, one hour, debug manual stop, application exit, or the experimental all-zero heuristic after prior active telemetry. The heuristic can be disabled. See [architecture](docs/ARCHITECTURE.md), [roadmap](docs/ROADMAP.md) and [validation](docs/VALIDATION.md).
