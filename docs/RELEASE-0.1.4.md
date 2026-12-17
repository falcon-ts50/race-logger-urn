# race-logger-urn v0.1.4

- Команда завершения привязана к UUID заезда. Устаревшая вкладка не остановит следующий заезд и не отключит автозапись.
- После ручного завершения дождись закрытия файла и сохранения диагностики. Затем включи автозапись для следующего заезда.
- EVO отбрасывает кадр, если игра перешла в меню или на паузу во время чтения физики.

Форматы CSV и диагностики не менялись. После обновления перезагрузи открытые вкладки. Для внешних клиентов команда `POST /api/recordings/{id}/finish` заменяет `POST /api/recording/finish`. Возьми UUID из `GET /api/status` (поле `recording.recordingId`). Ответ 202 означает начало завершения. При 409 обнови состояние перед новой командой. Не повторяй завершение автоматически с новым UUID.

## English

Finish now targets the displayed recording UUID. Stale and duplicate requests return 409 without pausing detection. Re-enable automatic recording after finalization. EVO discards frames crossing a menu or pause transition. CSV and diagnostics formats are unchanged.

Refresh existing tabs. API clients should use `POST /api/recordings/{id}/finish` with the UUID from `GET /api/status` instead of the former unscoped endpoint. A 202 response starts finalization. On conflict, refresh status and let the user confirm the intended recording.
