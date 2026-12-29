# Race Logger 1.0.1 · Windows x64

## Угол руля

В «Шины → Угол руля» виден источник значения. EVO передаёт угол в градусах. В Rally логгер пробует получить диапазон из сохранённых настроек игры. Знак ≈ означает расчёт по этому диапазону или по ручной настройке. Старые заезды открываются без конвертации.

### Быстрая проверка

1. **EVO.** В новой записи на стоящей машине подержи руль по секунде в центре, на 90° влево и на 90° вправо. В «Шинах» проверь 0°, −90° и +90° без знака ≈. Источник — «Телеметрия EVO».
2. **Rally.** Запомни диапазон в игре, выйди со страницы настроек и начни запись. Повтори движения. Сверь диапазон в «Настройки Rally» с игрой. Если угол заметно расходится, отметь машину и состояние Soft Lock.
3. **Перенос.** Скачай ZIP одного из новых заездов и загрузи в 1.0.1. Источник и записанные показания должны сохраниться. Ручная поправка остаётся в браузере.

## Steering wheel angle

Open **Tyres → Steering wheel angle** to see the source. EVO can report degrees directly. Rally attempts to read the game's saved wheel range. The ≈ symbol indicates an estimate from this range or from a manual setting. Older runs need no conversion.

### Quick check

1. **EVO.** Start a recording and keep the car stationary. Hold the wheel at centre, 90° left and 90° right for one second each. Check for 0°, −90° and +90° without ≈ and the EVO telemetry label.
2. **Rally.** Note the range in the game and leave the settings screen before recording. Repeat the movements. Compare the saved range with the game. If the estimate differs substantially, note the car and Soft Lock setting.
3. **Sharing.** Export a new run to ZIP and import it in 1.0.1. Verify the source and recorded readings. Manual overrides stay in the browser.
