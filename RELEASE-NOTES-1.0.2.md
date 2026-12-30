# race-logger-urn v1.0.2

## Сравнение кругов и быстрые перекладки руля

- **Сравнение в EVO.** Загрузи ZIP другого пилота, открой свой заезд на той же трассе и выбери заезд и круг для сравнения. Можно вручную выбрать полный круг вне зачёта. Автоматический выбор по-прежнему учитывает только зачётные круги.
- **Педали.** Газ показан зелёным, тормоз красным в обеих темах.
- **EVO.** При разборе длинного заезда угол руля меняется в момент, когда игра передала новое значение. Короткие движения лучше видны и при перемотке назад.
- **EVO и Rally.** Панель точнее воспроизводит резкие изменения положения руля в процентах. Это также улучшает расчёт угла со знаком ≈.
- **Ник пилота.** Если доступны имя и фамилия пилота в EVO или ник в Rally, они появятся в именах новых файлов, истории, подписях графиков и отправляемом ZIP. Свою подпись можно задать один раз в логгере.
- **Обмен записями.** ZIP с ником открывай в 1.0.2 или новее. Старые архивы работают, колонки CSV прежние.
- **Часовой лимит.** После подтверждения сохранения нажми «Включить автозапись» в появившемся окне, чтобы продолжить в новом файле.
- **Потеря связи.** Вкладка пытается подключиться снова. Если логгер долго не отвечает, отдельное окно предложит перезапустить `RaceLogger.exe` и перейти в новую вкладку. Игру закрывать не нужно.

[Короткая проверка](https://github.com/falcon-ts50/race-logger-urn/blob/v1.0.2/docs/RELEASE-1.0.2.md)

## Lap comparison and fast steering corrections

- **EVO comparison.** Import another driver's ZIP, open your run on the same circuit and choose a reference recording and lap. You can select a complete invalid lap manually. Automatic selection still uses only valid laps.
- **Pedals.** Throttle is green and brake is red in both themes.
- **EVO.** The displayed steering angle changes when the recorded reading changes. Short corrections are easier to inspect in long sessions, including when seeking backwards.
- **EVO and Rally.** More accurate steering percentages during quick reversals also improve estimated angles marked with ≈.
- **Driver nickname.** When available, the in-game first and last name from EVO or nickname from Rally appears in new file names, shared ZIPs, history and comparison legends. You can also set a persistent override.
- **Sharing.** Open ZIPs with a nickname in 1.0.2 or newer. Old archives still work and the CSV columns are unchanged.
- **One-hour limit.** Select **Enable automatic recording** in the save confirmation dialog to continue in a new file.
- **Connection loss.** The tab keeps trying to reconnect. If the logger stays offline, a separate dialog prompts you to restart `RaceLogger.exe` and use the new tab. You can leave the game running.

[Quick check](https://github.com/falcon-ts50/race-logger-urn/blob/v1.0.2/docs/RELEASE-1.0.2.md#quick-check)
