# race-logger-urn

[English](#english) · [Русский](#русский) · [API](#api)

**EN** · Race Logger URN records **Assetto Corsa Rally** and **Assetto Corsa EVO** telemetry on Windows x64 and saves it as CSV. Import ZIPs from [Race Logger URN Mobile](https://github.com/falcon-ts50/race-logger-urn-vehicle-node/blob/main/mobile/README.md#english) to review phone recordings alongside simulator sessions. During a drive the local dashboard shows recording status. Afterwards, use the timeline to explore the available telemetry in your browser.

**RU** · Race Logger URN записывает телеметрию **Assetto Corsa Rally** и **Assetto Corsa EVO** на Windows x64 и сохраняет её в CSV. Импортируй архив ZIP из [Race Logger URN Mobile](https://github.com/falcon-ts50/race-logger-urn-vehicle-node/blob/main/mobile/README.md#русский), чтобы разбирать заезды с телефона и из симуляторов в одной истории. Во время заезда локальная панель в браузере показывает статус записи. После финиша можно изучать данные на общей шкале времени.

[**v1.0.3** · Release notes and quick test / Что нового и короткий план проверки](docs/RELEASE-1.0.3.md)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/session-analysis-dark.png">
  <img src="docs/images/session-analysis.png" alt="Elatia–Zeli at 0:51.73. Trajectory, tyres, pedals, speed, G-force and body slip / Элатия — Зели, 0:51.73. Траектория, шины, педали, скорость, перегрузки и скольжение">
</picture>

*Rally in an earlier version / Разбор Rally в предыдущей версии.*

## English

[Quick start](#quick-start-windows-x64) · [Phone recordings](#phone-recordings) · [Review a recording](#review-a-recording) · [Windows settings](#advanced-windows-settings) · [Development](#development) · [Русский](#русский)

### Quick start (Windows x64)

1. Open [GitHub Releases](https://github.com/falcon-ts50/race-logger-urn/releases). Under **Assets**, download the ZIP with `Windows-x64` in its name.
2. Extract **the whole ZIP** into one folder and run `RaceLogger.exe` from that folder. There is no installer, and Java is included.
3. The dashboard opens in your browser. If it does not, open [http://127.0.0.1:8080/](http://127.0.0.1:8080/) yourself.
4. Enter a driving session in Rally or EVO. Race Logger detects the active game and starts recording. When the run ends, open **Recording history** to review it or download its files. New recordings from both games go to `%USERPROFILE%\RaceLogger\recordings` by default.

You can switch back to the game or minimize the browser. Closing the last race-logger-urn tab finishes the recording and exits the app after a short delay.

**Each recording lasts up to 1 hour, including pauses.** The dashboard highlights the last five minutes. At the limit, automatic recording pauses. Once Race Logger confirms the file was saved, a dialog opens. Select **Enable automatic recording** to start a new file when the game sends telemetry. Data from the gap between files cannot be recovered.

**If the dashboard stops responding**, the current tab keeps trying to reconnect. If the logger stays offline, a separate dialog prompts you to restart `RaceLogger.exe` and use the newly opened tab. You can leave the game running. If you missed the save confirmation, check **Recording history** for the last run.

If a recording is still open when you finish driving, select **Finish current recording** to close the file and keep the dashboard open. Choose **Enable automatic recording** when you're ready for the next run.

The version in the upper-right corner comes from the packaged Maven build metadata (`pom.xml`). Developer runs without build metadata display `dev`.

The dashboard uses your browser's preferred language where available. Use the language selector in the header to switch between English and Русский. **Auto** follows your system colour scheme. Select **Light** or **Dark** to override it. The browser remembers both settings. To stop the server from the page, choose **Exit application** and wait for the confirmation that you can close the tab.

Leave Race Logger open when switching games. The dashboard identifies the game during capture. **EVO support is experimental.** Recordings with lap data also support corner-by-corner comparison. [EVO setup and first driving test](docs/EVO.md)

#### If Chrome blocks the download

Chrome may block the Windows ZIP containing `RaceLogger.exe`. Press **Ctrl+J** to see the warning for your download. Google lists uncommon or unfamiliar files as one possible reason. The exact trigger for this build is unknown. [Chrome download warnings](https://support.google.com/chrome/answer/6261569?hl=en)

<a name="phone-recordings--заезды-с-телефона"></a>

### My recordings and Imported

**My recordings** opens first. ZIPs from simulators and phones and recordings from manually opened folders appear in **Imported**. Drag a row onto the other tab or use the move action in **Source files**. This choice is saved in this browser. The original files stay in place.

### Delete a recording

When recording is idle, click **Delete** in either tab. Check the folder and file list before choosing **Delete permanently**. This removes the selected copy from disk without using the Recycle Bin, including files in a manually opened folder. Moving a row between tabs never moves its files. The logger keeps the daily number reserved.

For an imported recording, the downloaded ZIP stays on disk by default. To remove it too, check the full path and select **Also delete the ZIP from Downloads**. The browser remembers the last imported filename for this copy. The option appears only when the contents match a file of that name directly under `~/Downloads`. Other folders are never searched. For an older import, select the same ZIP again in this browser.

### Share a recording

In **Recording history**, click **Share** next to a completed run and send the downloaded ZIP. On the other PC, stop recording and choose **Open simulator ZIP** for EVO or Rally, or **Import phone ZIP** for a phone recording. Leave the ZIP intact. Both PCs need a build with these controls.

The simulator ZIP includes telemetry, recording details, diagnostics and any finalized channel files for that run. **Source files** offers individual CSV and JSON downloads for spreadsheets and troubleshooting. Received simulator runs stay in the recording directory under `shared` (256 runs, 2 GiB uncompressed per run). A phone ZIP may include GPS coordinates.

### Phone recordings

1. In the [mobile app](https://github.com/falcon-ts50/race-logger-urn-vehicle-node/blob/main/mobile/README.md#first-phone-test), open **Заезды** (recordings), tap **Поделиться ZIP** (share ZIP) and transfer the archive to the computer. The archive can contain precise coordinates. Check the recipient before sharing.
2. While the desktop recorder is idle, choose **Recording history → Import phone ZIP** and select the original ZIP without extracting it. Phone import is available from version 0.1.5.
3. Select a channel and move the cursor along the chart or timeline. Each channel retains its own sample times. A dash indicates missing data. The route appears when matching WGS84 coordinates are available.

The desktop keeps the original ZIP in the `mobile` subfolder of the recording directory. The run stays in the history after restart. Test and interrupted recordings are labelled. The phone's axes may differ from the car's axes.

[Mobile format, import limits and verification](docs/MOBILE.md)

### Gear indicator

Live telemetry and the speed card in simulator review show R, N or the forward gear number. Review uses the last recorded shift at the cursor, including in older CSVs with `gear_raw`. A dash indicates missing data or a gap.

### Tyres in recording history

At the start of a recording, the logger saves the game's tyre labels in `recordingFile.metadata.tyres` in the diagnostics JSON. EVO can report `front` and `rear` separately. Rally has a single `name`. These experimental fields may contain a category such as Soft or be empty. The logger keeps the reported value. Start a new recording after changing tyres and keep the diagnostics alongside the CSV.

For a phone recording, the optional `metadata.tyreModel` comes from the vehicle profile saved at the start of the run. Editing the profile later leaves earlier recordings intact.

<a name="review-a-recording--разбор-заезда"></a>

### Review a recording

The dashboard opens the latest completed recording. Select an older run in **Recording history**. Press **▶** to replay it, change playback speed with **1×** or drag the timeline to inspect one instant. Returning to a recording in the same tab restores its cursor. Speed, gear, engine RPM, pedals and steering come from the primary CSV when present. A dash indicates missing data.

**EVO laps.** The summary counts all laps, complete laps and valid laps. By default the comparison uses the fastest valid lap of the open recording. Click its time to jump to it.

- To compare another driver's run, import their ZIP and open your own run. Under **Reference recording**, choose an EVO run from **Imported** or **My recordings** with the same track name. You can compare different cars. Select **This recording** to compare laps within your session.
- Under **Reference lap**, choose a complete timed lap. You can select one marked **invalid** without changing the official best or valid lap count. Pit laps and partial laps are excluded. The difference is your selected lap time minus the reference time.
- The solid lines and filled dot follow your selected lap. The dashed lines and hollow dot follow the reference at the same position on the circuit. Turn comparison off to hide them. A gap in position data can interrupt the comparison.

**Trajectory.** Click or drag on the mini-map to jump to a corner. Choose **50 m**, **100 m** or **200 m** for the close-up. In EVO, the line changes continuously with longitudinal acceleration. Blue means deceleration, green is near zero, and yellow through red means increasing acceleration. The scale runs from **+1 g on the left** to **−2 g on the right** across all laps. Colours saturate at the ends, while the numeric reading shows the actual value. The mint ribbon shows the lateral load felt by the driver. In a steady left turn it extends to the right of the car, and in a right turn to the left. A wider ribbon means a stronger load. A label identifies positions estimated from another lap.

**Telemetry.** Switch the charts between the whole lap and the selected window without changing the map. Toggle speed, throttle and brake by clicking their names. Throttle is green and brake is red, both on a 0–100% scale. Use **−5 m / +5 m** to step along the path or the timeline to inspect a standstill. With the distance slider focused, the arrow keys step 5 m and Shift + arrow steps 25 m.

**Rally.** The stage view keeps its fixed orientation, original load scale and separate start and finish markers. The reference car measures **4.5 × 2 m** at every zoom level. Hatching indicates a body slip angle of at least 8° at 18 km/h or more. The angle describes travel relative to the car's longitudinal axis. Map and load data require a standard channel file or a legacy Channels capture. Without positions, use the recording timeline.

The tyre widget shows wheel RPM at the cursor. An amber outline marks sustained under-rotation during eligible straight-line braking. The assessment uses a rolling radius estimated from the same recording. A corner, low speed, light braking or insufficient calibration can leave the assessment unavailable while RPM is still visible. In Rally, the standard and legacy Channels profiles include wheel data. Baseline omits those channels. [Wheel RPM and braking analysis](docs/WHEEL-SLIP.md)

**Steering wheel angle.** Open **Tyres → Steering wheel angle** to check the source. New EVO recordings use the game's signed angle when available. For Rally the logger tries to read the wheel range from the local game settings once at the start of the recording. It stores the range and Soft Lock flag with the run. The game save stays on your PC.

**≈** indicates a linear estimate. A car's soft stop can affect the result. Enter a manual lock-to-lock range for that run to override the Rally setting or to use an older recording. Clear the field to restore automatic behaviour. The browser keeps manual overrides locally. A ZIP carries the recorded data. Open EVO archives containing a nickname with 1.0.2 or later.

The four wheels are deliberately oversized. The colour scale shows the minimum and maximum tyre temperatures in this recording. It is not a target operating range. The front wheel drawing follows the steering command. Tyre colours run from cooler to warmer within the recording, and a blue bar at each wheel shows relative pressure. The temperature and pressure units and the FL/FR/RL/RR wheel assignments are provisional for Rally 0.7. Missing samples and gaps have no reading.

The dashboard reports dropped CSV samples separately from gaps in simulator packets. During EVO LIVE, a warning appears if all primary physics readings remain zero for at least 0.5 seconds in consecutive packets. Check the recording around that time before drawing conclusions about the car or the simulator.

#### History and other recording folders

**Recording history** brings together both games, recordings in the configured output folder, older EVO recordings in `~/RaceLogger/evo/recordings`, and up to 256 runs under `~/RaceLogger/measurements`. Open a completed run for analysis or download its CSV and available diagnostics from the same row. Interrupted recordings and older CSVs without final diagnostics can still be downloaded.

To review a measurement ZIP, extract the **whole run** with `recordings`, its `.sessions` subfolder and all adjacent JSON and channel files. The app scans its standard folders automatically. For a different location, enter the full local path to `recordings` or its parent run folder in **Recording folder path**, then choose **Open recording folder**. **Refresh history** rescans the files without restarting the app.

Up to 32 additional folders are available read-only until the app closes. Enter an absolute local path. Network, UNC and relative paths are rejected. Each entry shows its source, so identical UUIDs in different folders stay separate. Both launchers allow review once recording finishes. Opening a folder leaves files and missing diagnostics untouched. To change the output for new recordings, set `--race-logger.recording-directory`.

[How folders are discovered](src/main/java/io/github/falconts50/racelogger/infrastructure/persistence/RecordingLibrary.java) · [How CSVs are listed](src/main/java/io/github/falconts50/racelogger/infrastructure/persistence/CsvRecordingStore.java)

<a name="measurement-profiles--измерение-нагрузки-и-новых-каналов"></a>

### Measurement profiles

During a Rally run, **RaceLogger.exe** saves the primary CSV and a compact `*-channels.csv` for the dashboard alongside its `*-channels.json` metadata. The default interval for the extra physics and position channels is 20 ms (50 Hz target) for the duration of the recording. Keep these files with the main CSV when moving a run.

| Windows launcher | Captured data |
|---|---|
| **Measure-Baseline.cmd** | Primary CSV only |
| **Measure-Standard.cmd** | Same channels as RaceLogger.exe |
| **Measure-Channels.cmd** | Primary CSV and bounded raw page samples |

The compact channel file stores 20 physics values and two position coordinates, with individual page times and validity. It includes all four wheel rotation channels. The raw Channels profile saves bounded page prefixes (800 bytes of physics and 1,588 bytes of graphics) for investigating additional fields. A field absent from the compact CSV can only be recovered if the raw samples contain it.

Each measurement launcher also records CPU and memory usage. Compare **Baseline** and **Standard** on the same stage. [Measurement guide](docs/MEASUREMENT.md)

<a name="windows-portable-version-advanced-usage"></a>

### Advanced Windows settings

`RaceLogger.exe` runs in the background without opening a console. When the server is ready, it tries to open Google Chrome, then falls back to the system browser and logs the dashboard URL.

Logs are saved by default to `%USERPROFILE%\RaceLogger\logs\race-logger.log`, with rotation so they do not grow indefinitely. For startup troubleshooting, run **RaceLoggerDebug.exe** instead. This optional launcher opens a console and enables the dashboard's debug controls. It uses the same recordings, logs and server port. Close an existing instance before switching launchers.

Automatic recording is enabled by default. Launch Race Logger before or during a drive. It monitors both games while idle and records one game per file. It resumes detection after the recording is finalized. You can drive a Rally stage followed by an EVO practice session in the same app instance. The dashboard shows the detection state and lets you enable or disable automation.

When debug controls are enabled, **Stop recording pauses automation**, so it cannot immediately restart the same session. Use **Enable automatic recording** to resume detection. **Start recording** starts a manual recording and also pauses automation. Disabling automation by itself leaves any current recording running.

Download CSV and diagnostics JSON from **Recording history**. New files use a readable date/number/track/car name and a matching `-diagnostics.json` sidecar after capture and file closing, so later recordings do not overwrite earlier diagnostics. Both files default to `~/RaceLogger/recordings`. Older UUID-named CSVs remain downloadable without migration or a required sidecar. A failed or forcibly interrupted recording may leave a partial CSV. Consult the sidecar's final state when one exists.

You can override startup settings in PowerShell.

```powershell
# Manual recording controls, with automation disabled
.\RaceLoggerDebug.exe --race-logger.auto-record.enabled=false
# Open the dashboard manually within the startup timeout
.\RaceLogger.exe --race-logger.open-browser=false
# Custom Chrome installation and HTTP port
.\RaceLogger.exe "--race-logger.chrome-executable=D:\Apps\Google Chrome\Application\chrome.exe" --server.port=8090
```

Browser settings do not install Chrome or change the Windows default browser. Automatic opening is enabled in the packaged executable. For a development JAR, opt in with `--race-logger.open-browser=true`.

Windows CI checks that the normal executable uses the GUI subsystem and the debug executable uses the console subsystem. It starts the packaged application with its bundled runtime, checks the no-page startup timeout, connects two real WebSocket clients, verifies that one remaining page retains the server, and checks graceful exit after the final page closes. To repeat that package smoke test after building the Windows image, run `./packaging/windows/Test-Package.ps1 -ImagePath dist/RaceLogger` in PowerShell.

#### Desktop lifetime and debug controls

The dashboard keeps one same-origin WebSocket connection per page. The final connection closing starts a **10-second grace period**. Opening or refreshing a page during that interval cancels exit. Switching to the game, minimizing Chrome or keeping the page in the background does not request shutdown. No JavaScript heartbeat or visibility timer determines whether the app should exit. A browser crash also closes its connections.

**Exit application** explicitly closes the whole app, including when another dashboard tab is open. It first suspends automatic detection and stops capture, then waits for CSV drain and final diagnostics before closing the server. If storage is blocked, the process continues waiting for file completion. It does not forcibly kill the writer.

| Setting | Default | Purpose |
|---|---|---|
| `race-logger.desktop.enabled` | `true` in both EXE launchers, `false` for a plain JAR | Tie process lifetime to dashboard connections |
| `race-logger.desktop.close-grace-seconds` | `10` | Last-page reconnect/refresh grace, 1..300 seconds |
| `race-logger.desktop.startup-timeout-seconds` | `120` | Exit if no page connects after readiness, 1..600 seconds |
| `race-logger.debug-controls` | `false`, `true` in RaceLoggerDebug.exe | Show and authorize manual Start/Stop |

The debug switch enables local development controls. It does not create an administrator account. The manual start and stop endpoints return 404 when it is off. To keep the server running without any browser page, use `--race-logger.desktop.enabled=false`. To enable manual controls without a console, use `--race-logger.debug-controls=true` with RaceLogger.exe.

### Recording file names

When a nickname is available, new files use `YYYY-MM-DD_NNN_nickname_track_car` for the CSV, diagnostics and shared ZIP. Without one, the nickname and its separator are omitted. Use **1.0.2 or newer** to import a ZIP with a nickname. Existing files still work.

EVO uses the driver's in-game first and last name. If the HUD cannot be attributed to the player or has no name, the logger tries the local EVO profile and falls back to its `nickname`. Rally uses `playerNick`. Availability depends on the game version and profile. Account IDs are never used as labels. To choose a public nickname, enter up to 32 characters under **Driver nickname and recording names**. This override survives restarts in the recording folder. Clear it to use the game again. Check the nickname before sharing a ZIP. Imported recordings retain their original labels.

```text
2026-12-03_001_Alex-Seven_Stage-1_Test-Car.csv
2026-12-03_001_Alex-Seven_Stage-1_Test-Car-diagnostics.json
2026-12-03_002_Stage-1_Test-Car.csv
```

The date is the recording request's date in the computer's local time zone. The daily number has at least three digits, continues after application restarts, and resets for a new date. Numbers may have gaps after failed or interrupted file creation. An already reserved number is not reused. Unicode letters and numbers are retained, separators and Windows-forbidden characters become hyphens, and long components are bounded. Names and downloads use the same basename. The history shows readable names with the newest recordings first.

Track and car labels are read once before capture from the optional AC-compatible static-memory prefix. Rally may leave either label empty, and these fields can contain internal IDs rather than localized display names. Missing, invalid or unstable names become `unknown-track` or `unknown-car`. Metadata failure does not stop physics recording. The Rally metadata interface is still experimental. See the [published AC fields](https://labs.assettocorsa.jp/documents/reference/shared_memory).

The same section accepts optional track and car overrides. **Apply to next recordings** takes effect for recordings requested after that action. A blank field uses simulator metadata. Track and car overrides reset when the app restarts. They do not rename an active or older recording. Per-field origins (`SIMULATOR`, `USER`, `UNKNOWN`) and raw labels are saved with the recording.

UUIDs remain stable internal/API identities. The storage folder contains an internal `.sessions` directory that reserves daily numbers and maps those identities to readable files before telemetry is written. Keep the whole recording directory when backing it up or moving it. Existing UUID-named files are still listed and exported under their original names.

### Automatic session detection

The Rally detector uses a physics-based heuristic. It requires at least three observations of advancing packet IDs, sustained for at least 300 ms, with `rpm > 0` or `speed_kmh > 0.5`. Idle probing runs every 100 ms. Actual start latency also includes scheduling and opening the recorder. A stationary countdown with a running engine qualifies. A frozen packet, inconsistent read, non-finite field or packet discontinuity resets confirmation. Existing active sessions can be detected when the app launches.

In Rally, the recorder finishes after five seconds without new packets or a five-second all-zero period after prior active telemetry, then resumes waiting. Brief nonzero glitches no longer reset that period. Resumption must contain advancing packets sustained for 300 ms (configurable). The recorder never ends a run on a nonzero frame alone. If activity continues, the zero period is cancelled, and if it quickly returns to zero the original deadline remains. An aborted countdown can therefore finish without the car ever moving. A recording failure or the one-hour recording limit pauses automatic recording until you explicitly enable it again.

EVO also checks the game’s session status and requires LIVE telemetry. A confirmed session keeps its game, CSV layout and channels until capture finishes. If both games qualify in the same detection cycle, EVO takes priority because it reports an explicit LIVE state. A brief EVO menu visit keeps the same CSV open for up to 120 seconds. An in-session pause has a separate 30-minute limit. Choose **Finish current recording** to close the file earlier.

If the game disappears between session detection and capture opening, automatic mode returns to waiting without creating a CSV. Confirmed activity also carries across that handoff, so exiting to zero telemetry before the collector's first read still arms the end timeout. An unavailable source is distinguished from unexpected native, timer and storage errors, which pause automation.

Rally still lacks a validated session flag. Replays or other AC-compatible telemetry may trigger detection. Short restarts can stay in a single CSV, and a pause that freezes packets for over five seconds can split a run. Verify these transitions in your game version.

| Startup property | Default | Range |
|---|---|---|
| `--race-logger.auto-record.enabled` | `true` | `true` or `false` |
| `--race-logger.auto-record.poll-interval-millis` | 100 ms | 20–1000 ms |
| `--race-logger.auto-record.start-delay-millis` | 300 ms | 100–5000 ms |

The dashboard switch lasts for the current app instance. Use the startup property for the next launch.

### Development

Use JDK 25 and Maven 3.9 or later. Run the JavaScript tests with Node.js. In a POSIX shell, the wildcard selects the packaged JAR after a clean build.

```sh
mvn clean verify
node --test "src/test/js/*.test.mjs"
java --enable-native-access=ALL-UNNAMED -jar target/race-logger-*.jar
```

Open [the local dashboard](http://127.0.0.1:8080/). On Linux you can start the server, inspect recordings and export files. Native simulator capture requires Windows x64. Change the port with `--server.port=8090` and the output folder with `--race-logger.recording-directory=/your/path`.

#### Branch naming

New task branches use `feature/YYYY-MM-DD-NN-short-description`, for example `feature/2026-12-03-01-code-review`. The date is the task's start date in Moscow time. `NN` is its zero-padded sequence for that day. Features, fixes and maintenance share this prefix, so alphabetical ordering also shows the order in which tasks started. A task keeps its identifier across later days, and the PR title begins with the same identifier. See [development instructions](AGENTS.md).

### Capture timing experiment

On Windows the default AUTO mode uses a native high-resolution one-shot waitable timer via FFM. The requested relative delay is 500 microseconds. Actual polling rate depends on overhead and scheduling. CSV writes run on a separate platform thread with an 8192-slot SPSC queue. A full queue drops the newest sample and counts it separately from source packet gaps. Stop drains the queue and closes the file.

Restart the application in PowerShell to compare the timer modes. First use the Java timer.

```powershell
.\RaceLogger.exe --race-logger.capture.timer=JAVA_PARK
```

Close the previous instance before starting the high-resolution timer.

```powershell
.\RaceLogger.exe --race-logger.capture.timer=WINDOWS_HIGH_RES
```

| Startup property | Default | Range |
|---|---|---|
| `--race-logger.capture.poll-interval-micros` | 500 µs | 100–10000 µs |
| `--race-logger.capture.queue-capacity` | 8192 | Power of two from 2 to 65536 |
| `--race-logger.capture.zero-frame-timeout-seconds` | 5 s | 0–60 s. Use 0 to disable the experimental end detector |
| `--race-logger.capture.resume-confirmation-millis` | 300 ms | 20–5000 ms |

On Windows, AUTO reports an error if it cannot open the native timer. On Linux, AUTO chooses JAVA_PARK.

The UI and diagnostics JSON expose requested delay, actual wait/read/sample interval/write timings, observed capture rate, estimated source gaps, writer count, queue drops and peak occupancy. Compare the same game settings and similar driving duration. See [validation](docs/VALIDATION.md).

<a name="limitations"></a>

### Diagnostics and limitations

Sidecar schema version 2 includes the recording UUID, automatic/manual trigger, requested/start/end UTC timestamps, termination reason, capture settings and final `RecordingStatus` with packet gaps, queue drops and timing summaries. Its `recordingFile` descriptor adds readable filenames, date, daily sequence and labels with their origins. Version 1 remains readable without that descriptor. Sidecars are published by a same-directory atomic rename. Failure to save metadata marks the run FAILED and pauses automation. The existing CSV stays available. A missing sidecar after a crash is not evidence that the CSV is complete.

Real-game tests have exercised automatic start and capture near 333 Hz. Rally 0.7 trajectory, body attitude, loads and tyre readings rely on candidate fields. Absolute G scale, tyre units, wheel slip classification and EVO support require separate validation. Recording can end after five seconds without new packets during active capture, at the one-hour limit, on manual stop or exit, or through the configurable Rally zero-frame detector.

[Architecture](docs/ARCHITECTURE.md) · [Roadmap](docs/ROADMAP.md) · [Validation](docs/VALIDATION.md) · [API](#api) · [Русский](#русский)

## Русский

[Быстрый старт](#быстрый-старт-windows-x64) · [Заезды с телефона](#заезды-с-телефона) · [Разбор заезда](#разбор-заезда) · [Настройки Windows](#расширенные-настройки-windows) · [Разработка](#разработка) · [English](#english)

### Быстрый старт (Windows x64)

1. Открой [GitHub Releases](https://github.com/falcon-ts50/race-logger-urn/releases). В разделе **Assets** скачай ZIP с `Windows-x64` в имени.
2. Распакуй **весь ZIP** в одну папку и запусти из неё `RaceLogger.exe`. Установщика нет, Java уже в архиве.
3. Панель откроется в браузере. Если она не открылась, зайди на [http://127.0.0.1:8080/](http://127.0.0.1:8080/) вручную.
4. Начни заезд в Rally или EVO. Логгер распознает игру и включит запись. После финиша открой **«Историю заездов»** для разбора или скачивания файлов. По умолчанию новые заезды обеих игр сохраняются в `%USERPROFILE%\RaceLogger\recordings`.

Можно переключаться в игру и сворачивать браузер. Если закрыть последнюю вкладку race-logger-urn, программа допишет запись и завершится после небольшой паузы.

**Одна запись длится до 1 часа с учётом пауз.** Панель выделяет последние пять минут. Через час автозапись приостановится. Когда логгер подтвердит сохранение файла, откроется окно. Нажми **«Включить автозапись»**. Как только игра передаст данные, начнётся запись в новый файл. Данные за время перерыва восстановить нельзя.

**Если панель перестала отвечать**, вкладка продолжит попытки подключиться к логгеру. Если связь долго не восстанавливается, отдельное окно предложит перезапустить `RaceLogger.exe` и перейти в открывшуюся вкладку. Игру закрывать не нужно. Если подтверждения сохранения не было, проверь последний заезд в **«Истории заездов»**.

Если после финиша запись ещё идёт, нажми **«Завершить текущую запись»**. Логгер закроет файл и оставит панель открытой. Перед следующим заездом нажми **«Включить автозапись»**.

Номер версии в правом верхнем углу берётся из метаданных сборки Maven (`pom.xml`). При запуске без метаданных отображается `dev`.

Панель подбирает язык по настройкам браузера. В шапке можно переключиться между русским и английским. Режим **Авто** следует системной теме. Рядом можно выбрать **Светлая** или **Тёмная**. Браузер запомнит язык и тему. Чтобы завершить работу кнопкой на странице, нажми **Выйти из приложения** и дождись сообщения, что вкладку можно закрыть.

При переходе из Rally в EVO оставь Race Logger открытым. Во время записи название игры появится в шапке панели. **Поддержка EVO экспериментальная.** Если в записи есть данные о кругах, можно сравнивать прохождение поворотов. [Как запустить EVO и проверить первый заезд](docs/EVO.md#первый-заезд)

#### Если Chrome блокирует скачивание

Chrome может заблокировать скачивание ZIP-архива с `RaceLogger.exe`. Нажми **Ctrl+J**, чтобы увидеть предупреждение для своей загрузки. По данным Google, одна из возможных причин — редкий или незнакомый файл. Точная причина для этой сборки неизвестна. [Справка Chrome о блокировке загрузок](https://support.google.com/chrome/answer/6261569?hl=ru)

### Мои и загруженные заезды

История открывается на вкладке **«Мои»**. Архивы из симуляторов и с телефона, а также записи из вручную открытых папок попадают в **«Загруженные»**. Перетащи строку на соседнюю вкладку или выбери «Данные» → «Перенести в „Мои“». Браузер запомнит выбор. Сами файлы останутся на месте.

### Как удалить заезд

Когда запись остановлена, нажми **«Удалить»** в любой вкладке. Проверь папку и список файлов, затем нажми **«Удалить навсегда»**. Логгер удалит выбранную копию с диска в обход корзины. Это касается и файлов в папке, открытой вручную. Перенос между вкладками не меняет расположение файлов. Номер заезда остаётся занятым.

По умолчанию скачанный архив остаётся на диске. Чтобы удалить и его, проверь полный путь и поставь галочку **«Также удалить ZIP из „Загрузок“»**. Браузер запоминает имя последнего импортированного файла для этой копии. Галочка доступна только при совпадении имени и содержимого архива в стандартной папке `~/Downloads`. В других папках логгер архивы не ищет. Для старого импорта повторно выбери тот же ZIP в этом браузере.

### Как поделиться заездом

В **«Истории заездов»** нажми **«Поделиться»** у завершённого заезда и отправь скачанный ZIP. На другом ПК останови запись и выбери **«Открыть заезд из ZIP»** для EVO или Rally либо **«Импорт ZIP с телефона»** для мобильной записи. Распаковывать архив не нужно. На обоих ПК нужна сборка с этими кнопками.

Архив из симулятора содержит телеметрию, сведения о заезде, диагностику и дополнительные каналы, если они записаны. В разделе **«Данные»** можно отдельно скачать CSV для таблиц и JSON для диагностики. Полученные заезды из симулятора хранятся в подпапке `shared` каталога записей (до 256 заездов, до 2 ГиБ на заезд без сжатия). В архиве с телефона могут быть GPS-координаты.

### Заезды с телефона

1. В [мобильном приложении](https://github.com/falcon-ts50/race-logger-urn-vehicle-node/blob/main/mobile/README.md#первый-тест-на-телефоне) открой **«Заезды»**, нажми **«Поделиться ZIP»** и передай архив на компьютер. Внутри могут быть точные координаты. Перед отправкой проверь получателя.
2. Когда запись на ПК остановлена, выбери **«История заездов» → «Импорт ZIP с телефона»** и укажи исходный ZIP без распаковки. Импорт доступен начиная с версии 0.1.5.
3. Выбери канал и перемещай курсор по графику или общей шкале времени. У каждого канала сохраняются собственные метки времени. Прочерк означает пропуск данных. Траектория появляется при наличии пар координат WGS84.

Логгер хранит исходный ZIP в подпапке `mobile` каталога записей. Заезд остаётся в истории после перезапуска. Тестовые и прерванные записи помечены. Оси телефона могут отличаться от осей машины.

[Мобильный формат, ограничения импорта и проверка](docs/MOBILE.md)

<a name="шины-в-истории-заездов--tyres-in-recording-history"></a>

### Индикатор передачи

В живых показаниях и рядом со скоростью в разборе видны R, N или номер передачи. При перемотке отображается передача на момент курсора, в том числе в старых CSV с `gear_raw`. При отсутствии данных или в разрыве записи виден прочерк.

### Шины в истории заездов

При старте записи логгер сохраняет переданные игрой обозначения шин в поле `recordingFile.metadata.tyres` диагностического JSON. В EVO передняя и задняя оси могут отличаться (`front` и `rear`). В Rally есть одно общее поле `name`. Эти экспериментальные поля могут содержать только категорию, например Soft, или оставаться пустыми. Логгер сохраняет их как есть. При смене шин начни новую запись. Переноси CSV вместе с JSON диагностики.

В мобильном заезде значение `metadata.tyreModel` берётся из профиля автомобиля на момент старта, если модель шин указана. Изменение профиля не влияет на прошлые записи.

### Разбор заезда

Панель открывает последнюю завершённую запись. Другой заезд можно выбрать в **«Истории заездов»**. Нажми **▶** для воспроизведения, **1×** для смены темпа или передвинь ползунок к нужному моменту. При возврате к записи в той же вкладке курсор останется на месте. Скорость, передача, обороты двигателя, педали и положение руля берутся из основного CSV. Прочерк означает, что данных нет.

**Круги EVO.** Сводка показывает, сколько всего кругов в записи, сколько полных и сколько зачётных. По умолчанию сравнение идёт с лучшим зачётным кругом открытого заезда. Нажми на его время, чтобы перейти к нему.

- Для сравнения с другим пилотом загрузи его ZIP и открой свой заезд. В поле **«Заезд для сравнения»** выбери запись EVO из «Загруженных» или «Моих» с тем же названием трассы. Машины могут быть разными. Для сравнения внутри одной записи выбери **«Этот заезд»**.
- В поле **«Круг для сравнения»** выбери полный круг с временем, в том числе **вне зачёта**. Лучший зачётный круг и статистика останутся прежними. Неполные круги и круги с заездом в боксы исключены. Разница — время текущего круга за вычетом времени выбранного для сравнения круга.
- Сплошные линии и закрашенная точка показывают текущий круг. Пунктир и контурная точка показывают второй круг в том же месте трассы. При отключении сравнения они исчезнут. Если в данных о положении есть разрыв, сравнение на этом участке может прерваться.

**Траектория.** Мини-карта показывает, где находится машина. Чтобы перейти к другому повороту, нажми на него или перетащи метку вдоль трассы. Для крупного плана выбери **50, 100 или 200 м**. В EVO цвет линии плавно меняется с продольным ускорением. Синий означает замедление, зелёный — ускорение около нуля, а переход от жёлтого к красному — усиление разгона. На всех кругах слева **разгон до +1 g**, справа **торможение до −2 g**. За её пределами цвет остаётся крайним, а число показывает фактическое значение. Мятная лента показывает, куда прижимает пилота. В устойчивом левом повороте она идёт вправо по ходу движения, в правом — влево. Чем шире лента, тем сильнее перегрузка. Если положение оценено по другому кругу, рядом с картой есть пояснение.

**Телеметрия.** Переключай графики между всем кругом и выбранным участком. Масштаб карты сохранится. Нажимай на названия каналов, чтобы скрыть или вернуть скорость, газ и тормоз. Зелёная линия показывает нажатие газа, красная — тормоза, обе от 0 до 100%. Для точного перемещения используй **−5 м / +5 м**, для разбора остановки — шкалу времени. На ползунке пути стрелки перемещают курсор на 5 м, а Shift со стрелкой — на 25 м.

**Rally.** Карта спецучастка сохраняет ориентацию, прежнюю шкалу нагрузок и отдельные метки старта и финиша. Кузов условного автомобиля размером **4,5 × 2 м** масштабируется вместе с трассой. Штриховка отмечает угол между продольной осью кузова и направлением движения от 8° при скорости от 18 км/ч. Для карты и перегрузок нужен файл каналов штатной записи или старого профиля Channels. Если координат нет, пользуйся шкалой времени.

Виджет шин показывает обороты колёс на выбранный момент. Янтарный контур отмечает устойчивое снижение оборотов колеса относительно ожидаемых при торможении по прямой. Радиус качения оценивается по этому же заезду. В повороте, на малой скорости, при слабом торможении или нехватке данных для калибровки обороты могут отображаться без оценки. В Rally штатная запись и старый профиль Channels содержат данные колёс, в Baseline их нет. [Обороты и разбор торможения](docs/WHEEL-SLIP.md)

**Угол руля.** Открой **«Шины → Угол руля»**, чтобы увидеть источник. В новых записях EVO логгер показывает угол от центра, когда игра его передаёт. В Rally он пробует прочитать настройки руля один раз перед записью. Вместе с заездом сохраняются диапазон и признак Soft Lock. Сам файл игры остаётся на компьютере.

**≈** означает расчёт по линейной шкале. Ограничитель конкретной машины может повлиять на результат. Для старого заезда или поправки в Rally введи полный диапазон от упора до упора. Чтобы вернуть автоматический режим, очисти поле. Браузер запоминает ручную поправку отдельно для каждого заезда. В ZIP передаются записанные данные. Архивы EVO с ником открывай в версии 1.0.2 или новее.

Все четыре колеса увеличены для наглядности. Границы цветовой шкалы соответствуют минимальной и максимальной температуре шин в этой записи. По ним нельзя судить об оптимальном рабочем диапазоне резины. Передние колёса на схеме поворачиваются вслед за рулём. Цвета шин показывают изменение температуры в пределах заезда, синие полосы — относительное давление. Для Rally 0.7 единицы измерения температуры и давления и привязка FL/FR/RL/RR к колёсам ещё требуют проверки. В местах пропусков показаний нет.

Панель отдельно показывает пропуски пакетов симулятора и потери при записи CSV. В режиме EVO LIVE предупреждение появляется, если все основные показания физики остаются нулевыми не менее 0,5 секунды подряд. Перед выводами о поведении машины или симулятора проверь запись в этот момент.

#### История и другие папки записей

**«История заездов»** объединяет записи обеих игр в настроенной папке, старые записи EVO из `~/RaceLogger/evo/recordings` и до 256 заездов из `~/RaceLogger/measurements`. В строке завершённого заезда доступны разбор, CSV и диагностический JSON, если он есть. Отсюда же можно скачать CSV прерванного заезда или старую запись без диагностики.

Чтобы посмотреть измерительный ZIP, распакуй **весь заезд**. Сохрани каталог `recordings`, вложенную папку `.sessions` и соседние файлы каналов и JSON. Логгер сам проверит стандартные папки. Для другого расположения вставь полный локальный путь к `recordings` или родительской папке заезда в поле **«Путь к папке записей»** и нажми **«Открыть папку заезда»**. Кнопка **«Обновить историю»** перечитывает список без перезапуска программы.

До закрытия приложения можно подключить до 32 дополнительных папок только для чтения. Указывай абсолютный локальный путь. Сетевые, UNC и относительные пути не поддерживаются. Для каждой записи видна исходная папка. Файлы с одинаковым UUID в разных папках остаются отдельными записями. В обоих режимах запуска разбор доступен после завершения записи. При открытии папки логгер не меняет файлы и не создаёт недостающую диагностику. Для смены папки новых записей служит параметр `--race-logger.recording-directory`.

[Выбор папок](src/main/java/io/github/falconts50/racelogger/infrastructure/persistence/RecordingLibrary.java) · [Поиск CSV](src/main/java/io/github/falconts50/racelogger/infrastructure/persistence/CsvRecordingStore.java)

### Профили измерений

При записи Rally программа **RaceLogger.exe** сохраняет рядом с основным CSV файлы `*-channels.csv` с данными для приборов и `*-channels.json` с описанием записи. Дополнительные каналы физики и координат опрашиваются до конца заезда с целевым интервалом 20 мс (50 Гц). При переносе сохрани все три файла вместе.

| Запуск в Windows | Что записывает |
|---|---|
| **Measure-Baseline.cmd** | Только основной CSV |
| **Measure-Standard.cmd** | Те же каналы, что и RaceLogger.exe |
| **Measure-Channels.cmd** | Основной CSV и диагностические снимки страниц памяти |

Компактный файл хранит 20 физических параметров и две координаты с отдельными временными метками и признаками достоверности для каждой страницы. В него входят скорости вращения четырёх колёс. Профиль Channels сохраняет по 800 байт страницы физики и 1 588 байт страницы графики. Если в компактном CSV нет нужного поля, восстановить его можно только из сырых снимков, в которые оно попало.

Все три сценария также измеряют загрузку процессора и расход памяти. Сравни **Baseline** и **Standard** на одном спецучастке. [Инструкция по измерению](docs/MEASUREMENT.md)

### Расширенные настройки Windows

`RaceLogger.exe` работает без консоли. Когда сервер готов, программа пробует открыть Google Chrome. Если это не удалось, она открывает системный браузер и записывает адрес панели в лог.

По умолчанию лог хранится в `%USERPROFILE%\RaceLogger\logs\race-logger.log`. Ротация ограничивает размер файлов. Для диагностики запуска используй **RaceLoggerDebug.exe**. Он открывает консоль и включает отладочные кнопки на панели. Оба варианта используют одни и те же записи, логи и порт сервера. Перед сменой режима закрой запущенный экземпляр.

Автозапись включена по умолчанию. Запусти Race Logger до заезда или во время него. В ожидании программа следит за обеими играми. Данные каждой игры сохраняются в отдельный файл. После его закрытия поиск возобновляется. Можно проехать спецучасток в Rally и сразу перейти к тренировке в EVO. На панели виден статус поиска, там же можно отключить и включить автоматику.

В режиме отладки кнопка **«Остановить запись»** приостанавливает автоматику, чтобы тот же заезд не запустился повторно. Нажми **«Включить автозапись»**, когда будешь готов. **«Начать запись»** запускает запись вручную и также приостанавливает автоматику. Если просто выключить автозапись, текущий заезд продолжит записываться.

Скачать CSV и JSON диагностики можно из **«Истории заездов»**. После закрытия CSV логгер сохраняет рядом отдельный файл с окончанием `-diagnostics.json`. По умолчанию оба файла лежат в `~/RaceLogger/recordings`. Старые CSV с именами в формате UUID доступны для скачивания без переноса и без JSON. Если запись завершилась с ошибкой или прервалась, CSV может быть неполным. Проверь итоговый статус в JSON, если он есть.

Параметры запуска можно задать в PowerShell.

```powershell
# Ручная запись с отключённой автоматикой
.\RaceLoggerDebug.exe --race-logger.auto-record.enabled=false
# Открыть панель вручную до истечения времени ожидания
.\RaceLogger.exe --race-logger.open-browser=false
# Указать путь к Chrome и порт HTTP
.\RaceLogger.exe "--race-logger.chrome-executable=D:\Apps\Google Chrome\Application\chrome.exe" --server.port=8090
```

Настройки браузера не устанавливают Chrome и не меняют браузер Windows по умолчанию. Сборка EXE открывает панель автоматически. Для запуска из JAR включи это поведение параметром `--race-logger.open-browser=true`.

При сборке на Windows автоматические тесты проверяют, что обычный EXE работает без консоли, а отладочный — с консолью. Затем они запускают программу со встроенной Java, проверяют таймаут без открытых страниц и подключают два клиента WebSocket. После закрытия одного клиента сервер должен остаться доступным, после закрытия последнего — штатно завершиться. Для повторной проверки готовой сборки выполни в PowerShell `./packaging/windows/Test-Package.ps1 -ImagePath dist/RaceLogger`.

#### Время работы и отладка

Каждая вкладка панели поддерживает одно соединение WebSocket с тем же сервером. После закрытия последнего соединения программа ждёт **10 секунд**. Если за это время открыть или обновить вкладку, выход отменяется. Переход в игру, сворачивание Chrome и фоновый режим вкладки не запускают завершение. Программа не зависит от таймеров JavaScript или видимости страницы. При сбое браузера его соединения закрываются.

**«Выйти из приложения»** завершает всю программу, даже если открыты другие вкладки панели. Логгер приостанавливает автозапись, останавливает сбор данных и ждёт, пока запишутся оставшиеся строки CSV и итоговая диагностика. Если диск недоступен, процесс продолжит ждать завершения записи.

| Параметр | По умолчанию | Назначение |
|---|---|---|
| `race-logger.desktop.enabled` | `true` для обоих EXE, `false` для JAR | Связать время работы приложения с подключениями панели |
| `race-logger.desktop.close-grace-seconds` | `10` | Ожидание повторного подключения после закрытия последней вкладки, от 1 до 300 секунд |
| `race-logger.desktop.startup-timeout-seconds` | `120` | Ожидание первой страницы после запуска сервера, от 1 до 600 секунд |
| `race-logger.debug-controls` | `false`, в RaceLoggerDebug.exe — `true` | Показать и разрешить ручной запуск и остановку |

Режим отладки включает локальные функции разработчика. Отдельная учётная запись администратора не создаётся. При выключенной отладке запросы ручного запуска и остановки возвращают 404. Чтобы сервер работал без открытой панели, укажи `--race-logger.desktop.enabled=false`. Для ручного управления без консоли добавь к RaceLogger.exe параметр `--race-logger.debug-controls=true`.

### Имена файлов

Если известен ник, файлы CSV, диагностики и архив ZIP получают общую основу `YYYY-MM-DD_NNN_ник_трасса_машина`. Без ника остаётся прежняя схема. Для импорта ZIP с ником нужна версия **1.0.2 или новее**. Старые записи по-прежнему открываются.

В EVO ником служат имя и фамилия пилота из игры. Если в телеметрии их нет или камера показывает чужую машину, логгер проверяет имя и фамилию в локальном профиле EVO, затем поле `nickname`. В Rally используется `playerNick`. Доступность зависит от версии игры и профиля. Идентификатор аккаунта в подпись не попадает. В разделе **«Ник пилота и названия записей»** можно задать свой ник до 32 символов. Он сохраняется в папке записей и после перезапуска. Очисти поле, чтобы снова брать ник из игры. Перед отправкой ZIP проверь, какой ник указан. У загруженных записей остаются исходные подписи.

```text
2026-12-03_001_Alex-Seven_Stage-1_Test-Car.csv
2026-12-03_001_Alex-Seven_Stage-1_Test-Car-diagnostics.json
2026-12-03_002_Stage-1_Test-Car.csv
```

Дата соответствует моменту запроса записи по местному времени компьютера. Порядковый номер содержит минимум три цифры, сохраняется после перезапуска и начинается заново с наступлением нового дня. Неудачная попытка создать файл может оставить пропуск в нумерации. Зарезервированные номера повторно не используются. Буквы и цифры Unicode сохраняются, разделители и недопустимые в Windows символы заменяются дефисами. Длина частей имени ограничена. При скачивании имена сохраняются. Новые записи в истории находятся сверху.

Перед стартом логгер один раз читает названия трассы и машины из начальной части совместимой с AC области статических данных. В Rally поля могут оказаться пустыми или содержать внутренние идентификаторы. При отсутствии, нестабильности или ошибке чтения имени логгер подставляет `unknown-track` или `unknown-car` и продолжает запись физики. Интерфейс метаданных Rally пока экспериментальный. [Описание полей AC](https://labs.assettocorsa.jp/documents/reference/shared_memory)

Здесь же можно указать свои названия трассы и машины. Нажми **«Применить к следующим записям»**. Для пустого поля используются данные симулятора. Введённые названия действуют до перезапуска, текущие и прежние записи сохраняют свои имена. Вместе с записью сохраняются исходные значения полей и их происхождение (`SIMULATOR`, `USER`, `UNKNOWN`).

Внутри программы и в API идентификатором остаётся UUID. До начала записи логгер резервирует номер и связывает UUID с именем файла в каталоге `.sessions`. Для переноса или резервного копирования сохрани папку записей целиком. Старые файлы с UUID в имени остаются в списке и скачиваются под прежними именами.

### Автоматическое определение заезда

В Rally начало заезда определяется по данным физики. Нужны как минимум три наблюдения с растущими номерами пакетов на протяжении не менее 300 мс при `rpm > 0` или `speed_kmh > 0.5`. В ожидании программа проверяет данные каждые 100 мс. Дополнительная задержка зависит от планировщика и времени открытия файлов. Отсчёт перед стартом с работающим двигателем подходит под эти условия. Зависший пакет, несогласованное чтение, неконечное число или разрыв последовательности сбрасывают подтверждение. Программа может распознать и заезд, который уже идёт при запуске.

В Rally запись завершается после пяти секунд без новых пакетов или пяти секунд нулевых показаний после активной телеметрии. Краткий ненулевой выброс не сбрасывает отсчёт. Для подтверждения возобновления нужны пакеты с растущими номерами на протяжении 300 мс. Значение настраивается. На самом ненулевом кадре запись не завершается. Если данные быстро вернулись к нулю, прежний срок остаётся в силе. Поэтому отменённый старт может закончиться записью без движения. Ошибка записи или часовой лимит приостанавливают автоматику до повторного включения.

EVO дополнительно проверяет статус игры и начинает запись только в режиме LIVE. Игра, формат CSV и набор каналов закрепляются до конца записи. Если в одном цикле подходят обе игры, приоритет получает EVO с явным статусом LIVE. При переходе в меню EVO логгер сохраняет тот же CSV открытым до 120 секунд. Для паузы во время заезда действует отдельный лимит в 30 минут. Чтобы закрыть файл раньше, нажми **«Завершить текущую запись»**.

Если игра закрылась между обнаружением заезда и началом записи, программа вернётся в режим ожидания без создания CSV. Подтверждённая активность сохраняется при переходе к записи. Если телеметрия обнулилась ещё до чтения первого кадра, таймер завершения всё равно сработает. Непредвиденные ошибки доступа к памяти игры, таймера или диска приостанавливают автоматику.

В Rally пока нет проверенного признака состояния заезда. Повтор или другой источник совместимых с AC данных может запустить запись. Короткий рестарт может остаться в том же CSV, а пауза с остановкой пакетов более чем на пять секунд — разделить заезд на несколько файлов. Проверь эти переходы в своей версии игры.

| Параметр запуска | По умолчанию | Диапазон |
|---|---|---|
| `--race-logger.auto-record.enabled` | `true` | `true` или `false` |
| `--race-logger.auto-record.poll-interval-millis` | 100 мс | 20–1000 мс |
| `--race-logger.auto-record.start-delay-millis` | 300 мс | 100–5000 мс |

Переключатель на панели действует до закрытия приложения. Для следующего запуска используй параметр командной строки.

### Разработка

Нужны JDK 25 и Maven 3.9 или новее. Тесты JavaScript запускаются через Node.js. В оболочке POSIX после чистой сборки шаблон подставит имя собранного JAR.

```sh
mvn clean verify
node --test "src/test/js/*.test.mjs"
java --enable-native-access=ALL-UNNAMED -jar target/race-logger-*.jar
```

Открой [локальную панель](http://127.0.0.1:8080/). На Linux доступны сервер, просмотр и экспорт файлов. Для сбора телеметрии из игр нужна Windows x64. Порт меняется через `--server.port=8090`, каталог записей — через `--race-logger.recording-directory=/your/path`.

#### Имена веток

Для новой задачи используй ветку `feature/YYYY-MM-DD-NN-short-description`, например `feature/2026-12-03-01-code-review`. Дата берётся на момент начала задачи по московскому времени. `NN` — двузначный порядковый номер за день. Общий префикс помогает сортировать доработки, исправления и обслуживание по дате начала. При продолжении в другой день идентификатор сохраняется. С него же начинается заголовок PR. [Правила разработки](AGENTS.md)

### Измерение интервалов записи

В Windows режим AUTO использует через FFM одноразовый таймер высокого разрешения с ожиданием. Запрошенная задержка составляет 500 мкс. Фактическая частота опроса зависит от накладных расходов и планировщика. CSV записывается в отдельном платформенном потоке через очередь SPSC на 8192 элемента. При переполнении отбрасывается самый новый отсчёт. Счётчик таких потерь ведётся отдельно от пропусков пакетов источника. При остановке логгер записывает все оставшиеся в очереди отсчёты и закрывает файл.

Для сравнения режимов перезапускай приложение из PowerShell. Сначала используй таймер Java.

```powershell
.\RaceLogger.exe --race-logger.capture.timer=JAVA_PARK
```

Закрой предыдущий экземпляр перед запуском таймера высокого разрешения.

```powershell
.\RaceLogger.exe --race-logger.capture.timer=WINDOWS_HIGH_RES
```

| Параметр запуска | По умолчанию | Диапазон |
|---|---|---|
| `--race-logger.capture.poll-interval-micros` | 500 мкс | 100–10000 мкс |
| `--race-logger.capture.queue-capacity` | 8192 | Степень двойки от 2 до 65536 |
| `--race-logger.capture.zero-frame-timeout-seconds` | 5 с | 0–60 с. Значение 0 отключает экспериментальное определение конца заезда |
| `--race-logger.capture.resume-confirmation-millis` | 300 мс | 20–5000 мс |

В Windows режим AUTO сообщает об ошибке, если не удалось открыть системный таймер. На Linux режим AUTO выбирает JAVA_PARK.

Панель и JSON диагностики показывают запрошенную задержку, фактическое время ожидания, чтения и записи, интервалы между отсчётами, частоту сбора, оценку пропусков пакетов, число записанных и потерянных отсчётов и максимальное заполнение очереди. Сравнивай заезды при одинаковых настройках игры и близкой длительности. [Проверка результатов](docs/VALIDATION.md)

### Диагностика и ограничения

JSON диагностики версии 2 содержит UUID записи, способ запуска, время запроса, начала и конца в UTC, причину завершения, настройки и итоговый `RecordingStatus` с пропусками пакетов, потерями очереди и статистикой времени. В `recordingFile` сохраняются читаемые имена файлов, дата, номер и подписи полей с указанием источника. Версия 1 читается без этого раздела. JSON публикуется атомарным переименованием в том же каталоге. При ошибке сохранения метаданных запись получает статус FAILED, автозапись приостанавливается, а CSV остаётся доступным. Если после сбоя нет JSON, полнота CSV неизвестна.

В реальных игровых заездах проверены автозапуск и запись с частотой около 333 Гц. Траектория, положение кузова, перегрузки и данные шин Rally 0.7 опираются на экспериментальные поля. Шкала перегрузок, единицы измерения шин, оценка скольжения колёс и поддержка EVO требуют отдельной проверки. Запись может завершиться после пяти секунд без новых пакетов во время активного заезда, по часовому лимиту, при ручной остановке, выходе или срабатывании настраиваемого детектора нулевых кадров Rally.

[Архитектура](docs/ARCHITECTURE.md) · [План разработки](docs/ROADMAP.md) · [Проверка результатов](docs/VALIDATION.md) · [API](#api) · [English](#english)

## API

[English](#english) · [Русский](#русский)

**EN** · Keep the server on the local loopback interface. All POST requests require `X-Race-Logger: 1`. Recording commands are rejected once shutdown begins. CSV and diagnostic exports for an active session return 409 until finalization completes.

**RU** · Оставь сервер на адресе 127.0.0.1. Для всех POST-запросов нужен заголовок `X-Race-Logger: 1`. После начала выхода из приложения команды управления записью отклоняются. Пока файлы активной записи не закрыты, запросы экспорта CSV и диагностики возвращают 409.

| Endpoint / Запрос | English | Русский |
|---|---|---|
| `GET /api/status` | Recording and automatic-detection state, live diagnostics | Состояние записи, автопоиска и текущая диагностика |
| `GET /api/version` | Application version | Версия приложения |
| `GET /api/measurement` | Process ID, channel settings and raw sampling status | Идентификатор процесса, настройки каналов и состояние записи сырых данных |
| `GET /api/telemetry/live` | Latest frame during capture | Последний кадр во время записи |
| `GET /api/sessions` | UUIDs of finished CSVs | UUID завершённых CSV |
| `GET /api/sessions/details` | Readable filenames, dates, sequence, labels and origins, newest first | Имена файлов, даты, номера, подписи и их источники. Сначала новые записи |
| `GET /api/sessions/{id}/export` | CSV download | Скачать CSV |
| `GET /api/analysis/history` | Dashboard history with completed and download-only entries, per-file actions and discovery warnings | История заездов, доступные действия для каждого файла и предупреждения о проблемах при поиске записей |
| `GET /api/analysis/sessions` | Completed simulator recordings sorted by start time. The index includes source, stage, car, duration in seconds and trajectory availability when known | Завершённые игровые заезды по времени старта с источником, трассой, машиной, длительностью и наличием траектории, если оно известно |
| `GET /api/sessions/{id}/analysis?source={source}` | Time-aligned overview from a library source. Omitting `source` selects the current output folder | Синхронизированный обзор записи из выбранной папки. Без `source` используется текущий каталог записи |
| `GET /api/sessions/{id}/analysis/trajectory?time={seconds}&source={source}` | Local trajectory and native wheel RPM/braking candidates near the recording cursor, with interval bounds and cumulative horizontal distance | Траектория, обороты колёс и признаки блокировки вблизи выбранного момента с границами интервала и пройденным расстоянием по горизонтали |
| `GET /api/sessions/{id}/analysis/pedals?from={seconds}&to={seconds}&source={source}` | Primary pedal and speed samples for the selected recording-relative interval | Отсчёты педалей и скорости за интервал относительно старта записи |
| `POST /api/library/mobile` | Import one schema 1 ZIP body while idle. Requires `Content-Type: application/zip` and `X-Race-Logger: 1` | Импорт одного ZIP схемы 1 во время простоя. Тело запроса — архив, заголовок `Content-Type: application/zip` |
| `GET /api/library/mobile/sessions/{id}/analysis` | Mobile metadata, events, channel definitions and independent observations | Метаданные, события, описания каналов и отдельные измерения мобильной записи |
| `GET /api/library/mobile/sessions/{id}/export` | Download the original mobile ZIP | Скачать исходный ZIP с телефона |
| `GET /api/library/mobile/sessions/{id}/diagnostics` | Mobile diagnostics JSON | Диагностика мобильной записи в JSON |
| `GET /api/library/sessions` | Source-qualified simulator recordings, directory origins, analysis eligibility and discovery warnings | Записи симуляторов с исходными папками, доступностью анализа и предупреждениями при поиске |
| `POST /api/library/folders` | Register an existing local folder for read-only review (`{"path":"absolute local path"}`) | Добавить существующую локальную папку для чтения. В поле `path` нужен абсолютный путь |
| `GET /api/library/{source}/sessions/{id}/export` | Download the CSV from this source, including legacy files | Скачать CSV из указанной папки, включая старые записи |
| `GET /api/library/{source}/sessions/{id}/diagnostics` | Download this source's saved diagnostics when present | Скачать диагностику записи из указанной папки, если она есть |
| `GET /api/sessions/{id}/diagnostics` | Persisted JSON download. Returns 404 for older/missing sidecars | Сохранённый JSON диагностики. При отсутствии файла возвращается 404 |
| `GET /api/application` | Desktop/debug settings, connected page count and shutdown state | Настройки приложения и отладки, число подключённых страниц и состояние завершения работы |
| `WS /api/application/presence` | Same-origin page lifetime connection and shutdown notification | Соединение WebSocket между панелью и её сервером для контроля времени работы и уведомления о выходе |
| `POST /api/recording/auto/{true\|false}` | Enable/pause detection. Current capture continues | Включить или приостановить автопоиск. Текущая запись продолжится |
| `GET /api/recording/labels`, `POST /api/recording/labels` | Read or set track, car and nickname overrides for future recordings. Omit `nickname` to keep it or send `""` to clear it | Прочитать или задать трассу, машину и ник для следующих записей. Без `nickname` сохранится текущая настройка, `""` вернёт выбор игре |
| `POST /api/recording/start`, `POST /api/recording/stop` | Manual start and stop in debug mode | Ручной запуск и остановка в режиме отладки |
| `POST /api/recordings/{id}/finish` | Finish the current recording by ID and pause automation | Завершить текущую запись по идентификатору и приостановить автозапись |
| `POST /api/application/shutdown` | Acknowledge graceful application exit with HTTP 202 | Запросить штатное завершение приложения и получить подтверждение HTTP 202 |
| `POST /api/application/shutdown?wait=true` | Request exit and wait for the recorder's final shutdown result | Запросить выход и дождаться итогового результата завершения записи |
| `GET /api/application?wait=true` | Observe the final result of an ongoing shutdown, or get current status if running | Получить итог текущего завершения работы или статус работающего приложения |
