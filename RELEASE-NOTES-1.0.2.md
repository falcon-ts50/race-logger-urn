# race-logger-urn v1.0.2

## Сравнение кругов и быстрые перекладки руля

- **Сравнение в EVO.** Загрузи ZIP другого пилота, открой свой заезд на той же трассе и выбери заезд и круг для сравнения. Можно вручную выбрать полный круг вне зачёта. Автоматический выбор по-прежнему учитывает только зачётные круги.
- **Педали.** Газ показан зелёным, тормоз красным в обеих темах.
- **EVO.** При разборе длинного заезда угол руля меняется в момент, когда игра передала новое значение. Короткие движения лучше видны и при перемотке назад.
- **EVO и Rally.** Панель точнее воспроизводит резкие изменения положения руля в процентах. Это также улучшает расчёт угла со знаком ≈.
- **Ник пилота.** Логгер пытается взять ник из EVO или Rally и добавляет его к именам новых файлов, в историю и на графики сравнения. Если поле игры пустое, ник можно задать в логгере один раз.
- **Обмен записями.** ZIP с ником открывай в 1.0.2 или новее. Старые архивы работают, колонки CSV прежние.

[Короткая проверка](https://github.com/falcon-ts50/race-logger-urn/blob/v1.0.2/docs/RELEASE-1.0.2.md)

## Lap comparison and fast steering corrections

- **EVO comparison.** Import another driver's ZIP, open your run on the same circuit and choose a reference recording and lap. You can select a complete invalid lap manually. Automatic selection still uses only valid laps.
- **Pedals.** Throttle is green and brake is red in both themes.
- **EVO.** The displayed steering angle changes when the recorded reading changes. Short corrections are easier to inspect in long sessions, including when seeking backwards.
- **EVO and Rally.** More accurate steering percentages during quick reversals also improve estimated angles marked with ≈.
- **Driver nickname.** If available from EVO or Rally, the nickname appears in new file names, history and comparison legends. You can also set a persistent override.
- **Sharing.** Open ZIPs with a nickname in 1.0.2 or newer. Old archives still work and the CSV columns are unchanged.

[Quick check](https://github.com/falcon-ts50/race-logger-urn/blob/v1.0.2/docs/RELEASE-1.0.2.md#quick-check)
