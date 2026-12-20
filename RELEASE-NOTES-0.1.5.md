# race-logger-urn v0.1.5

## Windows x64

Скачайте **RaceLogger-v0.1.5-Windows-x64.zip**, распакуйте весь архив в новую папку и запустите **RaceLogger.exe**. Java уже включена. Обновите открытые вкладки логгера. Старые CSV конвертировать не нужно.

Download **RaceLogger-v0.1.5-Windows-x64.zip**, extract the entire archive into a new folder and run **RaceLogger.exe**. Java is included. Refresh any open dashboard tabs. Existing CSV files need no conversion.

## Что нового

- **Передача и шины.** Передача видна в живых показаниях и рядом со скоростью при перемотке. В истории и разборе отображаются названия шин, которые симулятор передал при старте. Замены на пит-стопах пока не отслеживаются.
- **Обмен заездами.** Нажмите «Поделиться» и отправьте один ZIP. Получатель выбирает «Открыть заезд из ZIP» без распаковки. Повторный импорт того же архива не создаёт дубликат.
- **История.** Свои и загруженные заезды разделены по вкладкам. Записи можно перетаскивать между ними. Удаление после подтверждения стирает файлы с диска в обход корзины. Для совпадающего ZIP в стандартной папке «Загрузки» есть отдельная галочка.
- **Записи с телефона.** «Импорт ZIP с телефона» открывает каналы телеметрии и маршрут при наличии координат. Перед отправкой такого архива учитывайте, что в нём могут быть GPS-данные.
- **Качество записи.** Логгер предупреждает о потере кадров при переполнении очереди записи и о длительных нулевых показаниях в EVO.

На старых записях EVO и Rally проверены переключения передач. Также проверены обмен, перенос и удаление копии с сохранением оригинала. Отображение шин и завершение сессий в новых заездах обеих игр ещё предстоит проверить.

## What's new

- **Gear and tyres.** See the gear live or beside speed during replay. The history and review show tyre labels reported by the simulator at the start. Mid-session tyre changes are not tracked.
- **Sharing.** Choose **Share** and send one ZIP. The recipient can use **Open simulator ZIP** without extracting it. Importing the same archive twice keeps a single copy.
- **History.** Drag recordings between **My recordings** and **Imported**. Confirmed deletion permanently removes the selected files. Removing a matching ZIP in the default Downloads folder requires a separate checkbox.
- **Phone recordings.** Use **Import phone ZIP** to inspect telemetry channels and plot a route when coordinates are available. These archives can contain GPS data.
- **Recording quality.** The dashboard flags frames lost to a full recording queue and sustained zero readings in EVO.

Gear changes were checked on existing EVO and Rally recordings. Sharing, moving and deleting an imported copy while retaining the original were also checked. Tyre labels and session finalization still need verification on fresh runs in both games.
