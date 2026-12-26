# race-logger-urn v0.1.6

## Windows x64

Скачайте **RaceLogger-v0.1.6-Windows-x64.zip**, распакуйте весь архив в новую папку и запустите **RaceLogger.exe**. Java уже включена. Старые записи можно открыть без конвертации.

- **Первый круг в EVO.** При запуске логгера во время заезда первый зачётный круг отделяется от выездного даже при запоздалом сбросе таймера.
- **Старт и боксы.** На обзорной карте EVO одна отметка старта и финиша. Логгер ищет координаты машины игрока среди участников. Возврат в боксы через меню оставляет разрыв. Если старые координаты ненадёжны, карта показывает подписанную оценку или остаётся пустой.
- **Часовой лимит.** Время до остановки видно в панели. Последние пять минут выделены цветом. Через час с учётом пауз логгер сохраняет файл и приостанавливает автозапись. Нажмите **«Включить автозапись»**, чтобы продолжить в новом файле. Перезапуск игры и логгера не нужен.

[Короткий план проверки](https://github.com/falcon-ts50/race-logger-urn/blob/v0.1.6/docs/RELEASE-0.1.6.md). Захват координат в новой сессии EVO с соперниками и возобновление после часа в игре ещё предстоит проверить.

## What's new

Extract the entire **RaceLogger-v0.1.6-Windows-x64.zip** into a new folder and run **RaceLogger.exe**. Java is included. Existing recordings need no conversion.

- **First timed lap in EVO.** Starting the logger during a session now accounts for a delayed timer reset at the end of the out-lap.
- **Start line and pits.** The EVO overview uses one start/finish marker. The logger looks up the player's car among other participants. Returning to the pits through the menu leaves a gap. Unreliable coordinates in older files may result in a labelled estimate or an empty map.
- **One-hour limit.** The dashboard counts down to the limit and highlights the last five minutes. After one hour including pauses, the logger saves the file and pauses automatic recording. Select **Enable automatic recording** to continue in a new file without restarting the game or the logger.

[Quick test plan](https://github.com/falcon-ts50/race-logger-urn/blob/v0.1.6/docs/RELEASE-0.1.6.md#quick-check-in-english). Live EVO capture with other cars and re-enabling recording after an hour still need an in-game check.
