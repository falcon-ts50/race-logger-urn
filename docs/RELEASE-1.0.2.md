# Race Logger 1.0.2 · Windows x64

## Сравнение кругов и быстрые перекладки руля

На длинных заездах панель могла пропустить короткую коррекцию руля или показать следующий угол раньше времени. В 1.0.2 исправлено воспроизведение записанных углов EVO и уточнено отображение положения руля для обеих игр. Повторять заезд не нужно.

### Быстрая проверка

1. Загрузи ZIP заезда EVO на той же трассе. Открой свой заезд, выбери полный круг и в поле «Заезд для сравнения» выбери загруженный. Проверь пунктир на графиках и вторую точку перегрузок в повороте. Газ зелёный, тормоз красный.
2. Выбери «Этот заезд» и другой полный круг вне зачёта. Проверь разницу во времени и неизменность лучшего зачётного круга. Верни «Лучший зачётный».
3. Открой длинный заезд EVO, записанный в версии 1.0.1 или новее. Найди быструю перекладку и поставь воспроизведение на паузу. В «Шинах» проверь источник «Телеметрия EVO» и угол без знака ≈. Выбери ползунок времени и пройди перекладку стрелками вперёд и назад. В одной и той же точке угол должен совпадать в обоих направлениях.
4. Открой Rally или старый заезд EVO. Проверь, что процент поворота руля меняется вместе с колёсами на схеме. Если известен диапазон, расчётный угол отмечен знаком ≈.
5. Оставь поле «Ник пилота» пустым и запиши короткий заезд. Сверь имя и фамилию пилота EVO или ник Rally с историей и именем скачанного ZIP. Если игра не передала ник, задай его вручную для следующего заезда. Получателю ZIP с ником нужна версия 1.0.2 или новее.
6. Если заезд длится час, дождись окна с подтверждением сохранения. Нажми «Включить автозапись» и проверь, что в той же игровой сессии началась новая запись. До лимита снова должно быть около часа.

Если связь с логгером долго не восстанавливается, отдельное окно предложит перезапустить `RaceLogger.exe`. Перейди в новую вкладку и проверь историю. Старая вкладка продолжит попытки подключения. Игру закрывать не нужно.

## Lap comparison and fast steering corrections

On long runs the dashboard could miss a brief correction or display the next steering angle too early. Version 1.0.2 updates playback of recorded EVO angles and improves steering input fidelity for both games. Existing recordings work without a new drive.

### Quick check

1. Import an EVO ZIP from the same circuit. Open your own run, select a complete lap and choose the imported run under **Reference recording**. Check the dashed traces and hollow G-force dot in a corner. Throttle is green and brake is red.
2. Choose **This recording** and another complete lap marked invalid. Verify the time difference and that the official best is unchanged. Switch back to **Best valid**.
3. Open a long EVO run recorded in 1.0.1 or later. Find a quick steering reversal and pause playback. Under **Tyres**, check for the EVO telemetry source and a steering angle without ≈. Focus the time slider and use the arrow keys to step forward and back through the reversal. The angle at the same instant should match in both directions.
4. Open a Rally or older EVO run. Check that the input percentage follows the front wheel drawing. If a wheel range is available, the estimated angle is marked with ≈.
5. Leave **Driver nickname** empty and record a short run. Check the EVO driver name or Rally nickname against the history and downloaded ZIP name. If the game provides no nickname, enter an override for the next run. ZIPs with nicknames require 1.0.2 or newer.
6. If your drive reaches one hour, wait for the save confirmation dialog. Select **Enable automatic recording** and check that a new recording starts in the same game session with about an hour remaining.

If the connection stays down, a separate dialog prompts you to restart `RaceLogger.exe`. Switch to the new tab and check the recording history. The old tab keeps trying to reconnect. You can leave the game running.

### Источники данных о нике / Nickname sources

Чтение ника экспериментальное. Его нужно проверить на конкретной версии игры в Windows. Для EVO проверь, что в имени ZIP указаны имя и фамилия твоего пилота, в том числе после переключения камеры.

- EVO uses the player's in-game first and last name. The candidate [graphics layout](https://github.com/dSyncro/acevo-shared-memory/blob/9d54c2f/src/bindings/source/wrapper.hpp) has two `char[33]` fields at bytes 3020 and 3053. See also [the offset table](https://github.com/SpeedHQ/RaceIQ/blob/08024f3/packages/capture-formats/src/ac-evo/structs.ts). If the HUD name is unavailable or ambiguous, the logger tries `first_name` and `last_name`, then `nickname`, from [the local driver descriptor](https://steamcommunity.com/app/3058630/discussions/0/756141976595810946/). Check `Saved Games/ACE/local.driverdescriptor.json` first and the former `Documents/ACE` location only if the new folder is absent. See [the 0.5.2 folder migration](https://support.505games.com/hc/en/assetto-corsa-evo/articles/assetto-corsa-evo-0-5-2-update-steam-34). Availability in current profiles needs live validation.
- Rally tries the [AC-compatible static layout](https://labs.assettocorsa.jp/documents/reference/shared_memory) for `playerNick[33]` at byte 332. The preceding fields for personal names are skipped. This layout is provisional until confirmed in a live Rally session.
