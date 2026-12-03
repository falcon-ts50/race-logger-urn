# Baseline and Rally channel measurement

This diagnostic build combines the first two preparation tasks: measure the current capture pipeline, then collect candidate Rally channels for validation. It does not enable the analytical dashboard or implement validated EVO support.

The **Channels** profile adds an exploratory shared-memory probe with a requested interval of **20 ms (50 Hz)**. The existing primary CSV capture keeps its own timing. Comparing these profiles measures the cost of this probe; it does **not** establish the future cost of recording every advanced channel at 333 Hz.

## Быстрый запуск на Windows

1. Распакуй весь Windows ZIP этой сборки. Обычный запуск остаётся через **RaceLogger.exe**.
2. Перед измерением закрой предыдущий экземпляр Race Logger. Держи одинаковые настройки игры и браузера для обоих прогонов.
3. Подготовь Rally к контрольному заезду. Оставь выбранными одну машину и один спецучасток.
4. Запусти **Measure-Baseline.cmd**. Откроются панель и окно измерения. Дождись строки с PID приложения и каталогом результатов, затем начинай заезд.
5. Закончи заезд. Дай приложению сохранить запись. Измерение заканчивается через 300 секунд; его также можно завершить раньше через **Exit application** в панели или закрытием последней вкладки Race Logger.
6. После завершения первого процесса запусти **Measure-Channels.cmd** и повтори сценарий.
7. По возможности повтори Baseline ещё раз: порядок Baseline → Channels → Baseline помогает заметить изменение условий между прогонами.
8. Сохрани созданные папки измерений целиком.

CMD-файлы запускают входящий в Windows PowerShell с разрешением выполнения этого сценария в отдельном процессе. Постоянная политика Windows не меняется. Администраторские права и установка PowerShell 7 не требуются. Консоль относится к диагностическому запуску; обычный RaceLogger.exe остаётся без консоли.

Каталог по умолчанию:

~~~text
%USERPROFILE%\RaceLogger\measurements\
  YYYY-MM-DD_HHmmssfff-baseline-<id>\
  YYYY-MM-DD_HHmmssfff-channels-<id>\
~~~

Каждый запуск создаёт отдельную папку, в том числе собственный подкаталог recordings. Обычная история записей не смешивается с контрольными прогонами.

## Что сделать в контрольном заезде

Повторяй действия в обоих профилях приблизительно в одном порядке:

| Действие | Что проверяем |
|---|---|
| 10–15 секунд стоянки с работающим двигателем | Нули, стационарные значения, обновление пакетов |
| Плавный разгон по прямой | Продольную ось, знак ускорения, скорость |
| Сильное прямолинейное торможение | Знак замедления и каналы колёс |
| Поворот влево, затем вправо | Знак бокового ускорения, координаты и ориентацию |
| Поворот с отпусканием тормоза | Временное согласование управления и движения |
| Короткое контролируемое скольжение | Различие направления кузова и скорости, кандидаты slip |
| Пауза/продолжение и завершение сессии | Замершие значения, переходы и границы записи |

Равные условия нужны для сравнения нагрузки. Данные первого исследования нужны для проверки единиц и осей: существование изменяющегося поля ещё не подтверждает его физический смысл.

Если заметишь конкретный эпизод, запиши примерное время от начала заезда и действие. Это помогает сопоставить снимки с тем, что происходило в игре.

## Файлы результата

Каждая папка содержит:

- **process-metrics.csv** — примерно один отсчёт в секунду: CPU и память JVM-процесса Race Logger, состояние записи, количество кадров, пропуски источника, потери очереди и временные показатели захвата.
- **measurement.json** — профиль, время, пользовательские подписи, PID, число процессоров для нормализации CPU, хеши JAR, сводка измерения и результат завершения процесса.
- **application.log** — журнал именно этого запуска.
- **recordings/** — основные CSV и итоговая диагностика записей.
- В профиле Channels рядом с основной записью — **<имя>-probe.csv** и **<имя>-probe.json**: необработанные снимки страниц и итог проверки пробного захвата.

Проба ограничена интервалом 20 мс, длительностью и 30 000 снимков на одну запись (суммарно по двум страницам). Очередь содержит не больше 512 снимков. При достижении лимита основной CSV продолжает записываться; при переполнении теряются только новые снимки пробы, и их число сохраняется отдельно. Время в CSV пробы отсчитано от монотонного начала основной записи; UTC-якорь находится в JSON.

Пробные значения не подменяют основной CSV. Снимки страниц сохраняются в Base64 с временными отметками и информацией о согласованности пакета. Их семантика, единицы и пригодность на установленной версии Rally ещё требуют проверки.

## Как читать нагрузку

CPU измеряется по приращению накопленного процессорного времени процесса и монотонного времени между наблюдениями:

~~~text
cpu_one_core_percent = 100 × CPU_seconds_delta / wall_seconds_delta
cpu_machine_percent = cpu_one_core_percent / logical_processors
~~~

Например, 100% в первой колонке соответствует одному полностью занятому логическому процессору. При работе нескольких потоков это значение может превышать 100%. Вторая колонка нормирована на доступное сценарию число логических процессоров; оно сохранено в measurement.json.

- **working_set_bytes** — наблюдаемый рабочий набор процесса.
- **private_bytes** — выделенная процессу память, которой он не делится с другими процессами.
- Пики в JSON — максимумы наблюдений с шагом около секунды; краткий пик между наблюдениями может не попасть в них.
- Первое измерение начинается после готовности сервера. Старт JVM и финальное закрытие файлов не входят в среднее CPU.
- Запрос статуса выполняется раз в секунду в обоих профилях. При задержке запроса накопившиеся отсчёты не выполняются всплеском.
- Измеряется JVM-процесс Race Logger. Ожидающий родительский launcher, Chrome, PowerShell-измеритель и игра в эти показатели не входят. Время кадра игры этим сценарием не измеряется.

Для оценки активного захвата выбирай строки, у которых **recording_state** и **previous_recording_state** равны RECORDING. Строки ожидания и переходов полезны отдельно. Колонки счётчиков относятся к записи с указанным recording_id; их нельзя складывать как независимые события.

В итоговой диагностике каждой записи остаются окончательные счётчики после дописывания файла. Последний HTTP-статус в measurement.json может предшествовать финализации.

## Параметры запуска

Из папки с распакованным приложением:

~~~powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\Measure-RaceLogger.ps1 -Mode Baseline -DurationSeconds 300 -GameBuild "Rally build from menu" -Car "Car name" -Track "Stage name"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\Measure-RaceLogger.ps1 -Mode Channels -DurationSeconds 300 -GameBuild "Rally build from menu" -Car "Car name" -Track "Stage name"
~~~

GameBuild — подпись пользователя, а не автоматически проверенная версия игры. Car и Track сохраняются также как явные подписи для имён контрольных записей. Частота основного захвата задаётся штатными настройками приложения; этот сценарий её не переопределяет.

- DurationSeconds: 1–1800, по умолчанию 300. Это время наблюдения после готовности приложения, включая ожидание начала заезда.
- Port: по умолчанию 8080. Занятый порт вызывает отказ; сценарий не подключается молча к уже работающему приложению.
- OutputRoot: другой каталог для результатов.
- ImagePath: каталог, содержащий RaceLogger.exe, если сценарий запускается из исходников.
- NoBrowser и NoAutoRecording нужны для автоматической проверки пакета без игры.

При достижении лимита или Ctrl+C сценарий запрашивает штатное завершение приложения, предварительно повторно проверив PID сервера. Он не использует Kill/Stop-Process. Если запись долго завершается из-за диска, процесс остаётся работать и выдаётся предупреждение: нужно дать ему закончить сохранение.

## English quick reference

Run Measure-Baseline.cmd, complete a control run, close the application, then run Measure-Channels.cmd under comparable conditions. Both use the same packaged executable and 1 Hz process sampler. Channels adds the explicitly experimental 50 Hz shared-memory probe. Results are saved in separate timestamped folders under the user's RaceLogger/measurements directory.

The HTTP PID must belong to the launched executable itself or to its OS-verified direct jpackage child. Process IDs, executable path and creation time establish ownership before any mutation. It refuses an occupied port and never kills the recorder. Browser/game resource use and real-game telemetry correctness are outside this harness's measurements.

## Developer checks

~~~powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File packaging/windows/Test-Measurement.ps1 -ImagePath dist/RaceLogger
~~~

The script checks CPU normalization, locale-independent CSV fields, process identity rejection, both packaged profiles without a game/browser, process samples and graceful shutdown. Real Rally interpretation remains a manual Windows validation task.

Metric references:

- [Process.TotalProcessorTime](https://learn.microsoft.com/en-us/dotnet/api/system.diagnostics.process.totalprocessortime)
- [Process.WorkingSet64](https://learn.microsoft.com/en-us/dotnet/api/system.diagnostics.process.workingset64)
- [Process.PrivateMemorySize64](https://learn.microsoft.com/en-us/dotnet/api/system.diagnostics.process.privatememorysize64)
