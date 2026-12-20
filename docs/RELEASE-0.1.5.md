# race-logger-urn v0.1.5

## Что нового

- В истории появились вкладки «Мои» и «Загруженные». Категорию можно изменить перетаскиванием строки на соседнюю вкладку или через «Данные». Выбор хранится в браузере.
- Для обмена заездами в истории выбери «Поделиться» и отправь ZIP. Получатель открывает архив без распаковки через «Открыть заезд из ZIP» для EVO и Rally или «Импорт ZIP с телефона» для мобильной записи.

- В разборе рядом со скоростью видна передача в выбранный момент. В живых показаниях также доступны R, N и номера передач. Поддерживаются старые CSV с `gear_raw`.

- В истории и разборе видны названия шин, которые игра передала при старте. EVO может указывать разные названия для осей, Rally передаёт одно поле. Если игра сообщает только категорию, она сохраняется без догадок о модели.
- В истории доступен [импорт ZIP с телефона](MOBILE.md). Можно выбрать канал, просмотреть траекторию при наличии координат и повторно открыть заезд после перезапуска.
- Во время записи и при разборе появляются отдельные предупреждения о переполнении очереди CSV и о длительных нулевых показаниях EVO. Исходные кадры сохраняются. Предупреждение само по себе не останавливает запись.

Распакуй весь Windows ZIP в новую папку и запусти RaceLogger.exe. Обнови старые вкладки. Форматы CSV не менялись. Переноси CSV вместе с диагностикой и дополнительными файлами каналов.

## Быстрая проверка на Windows

1. **EVO.** Запомни название шин. Проедь круг, открой настройки на 10–15 секунд и вернись на трассу. Выйди в главное меню и нажми «Завершить текущую запись». В истории ожидается один заезд. Сверь название шин с игрой, проверь карту и педали. Перемотай через переключение с первой на вторую и обратно.
2. **Rally.** Закрой EVO, включи автозапись и проедь короткий спецучасток. Проверь, что Rally создала отдельную запись и анализ открылся без остановки сервера. Если заезд остался активным, отметь это и заверши его кнопкой.
3. **Обмен.** Нажми «Поделиться» у заезда Rally. Открой скачанный ZIP через «Открыть заезд из ZIP» и сверь карту с оригиналом. Копия должна быть в «Загруженных», оригинал — в «Моих».
4. **Перезапуск.** Закрой Race Logger штатно и запусти снова. Открой оба заезда и одну старую запись, если она есть. Проверь, что данные шин сохранились у нужных заездов.

Если игра не заполнила поле шин, зафиксируй, какое название было в игре. При сбое пригодятся время события, лог и файлы соответствующего заезда. Специально вызывать потерю кадров не нужно.

## Limits and diagnostics

The tyre fields are experimental start-of-recording labels. Changes during a pit stop are not tracked. Mobile ZIP import accepts schema 1 stored entries up to 64 MiB and 100,000 observations. GPS data may identify a location.

For EVO LIVE only, the logger counts accepted packets with zero throttle, brake, fuel, raw gear, RPM, steering and speed. A warning requires at least 0.5 seconds of consecutive zero packets. A missing packet, a pause or an interval over 100 ms breaks the sequence. These are heuristic thresholds. A warning does not prove a stop or a simulator failure. The CSV is unchanged.

The optional diagnostics field `recording.diagnostics.zeroPhysics` contains the total zero frames, number of sustained runs and the longest interval's start and duration in nanoseconds relative to the recording clock. Queue drops and estimated source gaps remain separate. Older recordings lack these metrics.
