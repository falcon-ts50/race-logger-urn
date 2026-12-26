# Race Logger 0.1.6 · Windows x64

## Короткая проверка за 10–15 минут

Распакуй весь ZIP в новую папку, запусти **RaceLogger.exe** и проверь версию **v0.1.6** в шапке. Старые заезды можно открыть из истории.

1. **Две записи Imola.** В записи с поздним запуском логгера первый зачётный круг **1:51,75** виден отдельно от выездного, лучший остался **1:46,63**. Всего 6 зачётных. В часовой записи с возвратами в боксы ожидаются 8 полных кругов, из них 3 зачётных. Переключи пару кругов. На обзорной карте одна и та же отметка старта и финиша.
2. **Один короткий заезд EVO с соперниками.** Закрой логгер и зайди в сессию. Запусти логгер на выездном круге, проверь обратный отсчёт и проедь чистый круг. Через меню вернись в боксы, постой несколько секунд, снова выедь и заверши запись. При просмотре проверь, что траектория следует за твоей машиной, чистый круг выделен отдельно, стоянка не добавила кругов, а на месте перемещения в боксы есть разрыв без прямой через трассу.
3. **Старая запись Rally.** Перемотай спецучасток. Метки старта и финиша остались раздельными, передача меняется вместе с записью.

### При следующем длинном заезде

Специально ждать час не нужно. После 55 минут предупреждение должно выделиться цветом. Через час с учётом пауз файл сохраняется, автозапись останавливается. Нажми **«Включить автозапись»**. При активной телеметрии начнётся новый файл, предыдущий останется в истории. Данные за время перерыва не записываются.

## Что изменилось

- В EVO задержка сброса таймера после выездного круга больше не должна скрывать первый зачётный круг.
- Логгер ищет координаты машины игрока среди участников. На обзорной карте EVO место старта и финиша определяется по полному кругу. Возврат в боксы через меню сохраняет разрыв.
- Если координаты в старом файле ненадёжны, возможна явная пометка о приблизительном положении по другому кругу из той же записи. Если опорного круга нет, карта может остаться пустой. Формат CSV сохранён.
- Обратный отсчёт и кнопка продолжения доступны в панели логгера. Лимит одной записи остался равен одному часу.

## Quick check in English

1. Reopen the two Imola recordings. The late-start sample has six valid laps, including the first at **1:51.75** and the best at **1:46.63**. The hour-long sample has eight complete laps, three valid. Check that the overview keeps one start/finish marker when switching laps.
2. Start the logger during an EVO out-lap with other cars present. Check the countdown, drive one clean lap, return to the pits via the menu, wait briefly, rejoin and finish recording. Check that the map follows your car, the timed lap stands alone, and the teleport leaves a gap without a connecting line or extra laps.
3. Scrub an existing Rally stage. Check its separate start and finish markers and the gear display.

On the next long run, look for the highlighted warning at 55 minutes. At one hour, including pauses, the file should be saved and automatic recording paused. Select **Enable automatic recording**. Active telemetry starts a separate file. The previous file remains in history.

Older EVO files with unreliable coordinates may show a labelled estimate based on another lap in the same file. Without a suitable reference, the map may be blank. No CSV conversion is needed.
