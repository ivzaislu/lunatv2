# Проверка воспроизведения dev/kotlin — 2026-12-06

## Границы сравнения
Изучены справочные ветки Luna Java dev/vod, ivzaislu/tiviate feature/stalker-vod-series и ivzaislu/tuneline main. Это анализ поведения, исходники/ресурсы внешних проектов не включались. LICENSE Tiviate и Tuneline — GPLv3; новая реализация Kotlin написана для Luna отдельно. Анализ не означает завершённый аудит всех зависимостей.

| Область | Luna Java dev/vod | Tiviate | Tuneline | Решение Luna Kotlin |
|---|---|---|---|---|
| Watchdog | ProgressWatchdog: отдельные сроки ожидания/застывшей позиции, 25/12 с | Recovery.StallWatchdog: 20/10 с; Reconnector сбрасывает попытки при onPlaying | PlayerController: повторы ошибок/окончания live, fresh resolve; отдельный watchdog в просмотренном контроллере не найден | StreamWatchdog: 15 с неподвижной позиции; buffering max(30 с, max buffer + 15 с). Пауза/audio suppression исключены. Общие пять попыток за запрос не сбрасываются кратким PLAYING. |
| AFR | RefreshRatePolicy: целая кратность, сохранение разрешения, дробные частоты отдельно | FrameRateMeter и RefreshRateTest: оценка по timestamps, включая TS без объявленного FPS | FrameRate.FrameRateEstimator/DisplayModeSwitcher: оценка timestamps, supportedModes того же разрешения | Только стабильный объявленный FPS (5 с); строгий cadence, no-resolution-change, reversible window preference, OFF по умолчанию. Оценка по кадрам отложена. |
| Аудио | IptvRenderersFactory и AudioOutputMode: AUTO/PCM, ограничение encoded sink | Media3Engine: настройка passthrough/PCM через audio sink | PlayerController: отдельные decoder recovery/FFmpeg audio сценарии | AUTO делегирует capability detection Media3, PCM запрещает encoded sink/offload. Дополнительные декодеры не добавляются. Выбор сохраняется при reconnect. |
| Статистика | TransferStats отдельно измеряет HTTP payload, не media bitrate | Media3Engine: format bitrate, decoder counters, bandwidth estimate | PlayerController: format metadata/videoInfo | Объявленный video bitrate/FPS явно подписаны, decoder names из AnalyticsListener, counters с ensureUpdated, audio format/buffer. HTTP rate/измеренный FPS пока отсутствуют. |
| OSD и шкала | Отдельные finite/live сценарии | Live ZapBanner/OptionsPanel/SeekBar и отдельный VodPlayerScreen | Отдельные playback/VOD UI | Собственные Compose-компоненты, общая шкала по seekable + duration, независимая от PlaybackKind. Live/archive — карточки, VOD/recording — компактные действия. |

## Что подтверждает проверка
CI запускает JDK 17, Gradle 8.9, :core:test и :app:testDebugUnitTest, включая компиляцию приложения. APK не собирается. Успех CI не доказывает TV-навигацию, переключение HDMI, наличие AC3/EAC3 decoder, фактическое восстановление режима или соответствие макету.

Аппаратные сценарии Android TV 11 API 30 и API 36 в этом сеансе не запускались: подключение и аппаратные прогоны не выполнялись; локальная Java не найдена. Графитовые цвета, приглушённый бирюзовый, нижний градиент и карточки остаются ориентиром; скриншот пользователя — макет полного Live OSD. Реальные channel metadata/EPG, кнопки каналов/телегида подключаются с каталогом, фиктивные данные не добавляются.

Канал из catch-up/архива, записи и реально seekable live должен использовать общую шкалу. Обычный live без seek её не получает. Серверный archive seek, DVR и Timeshift пока не реализованы. EPG-прогресс передачи и seek playback timeline — разные возможности.

## Официальные API
- [Display mode preference](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#preferredDisplayModeId): supported mode IDs, 0 означает отсутствие предпочтения, ОС может отклонить запрос.
- [Media3 1.5.1 DefaultRenderersFactory](https://github.com/androidx/media/blob/1.5.1/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/DefaultRenderersFactory.java)
- [Media3 1.5.1 ForwardingAudioSink](https://github.com/androidx/media/blob/1.5.1/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/audio/ForwardingAudioSink.java)
- [Media3 1.5.1 AnalyticsListener](https://github.com/androidx/media/blob/1.5.1/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/analytics/AnalyticsListener.java)

Дополнение по скриншоту: шкала помещена над действиями во всех seekable-компоновках. Явный выбор режима direct-теста предотвращает путаницу между Live и компактным VOD. Новый unit test проверяет seek-capability всех PlaybackKind; визуальная TV-проверка отдельно.
