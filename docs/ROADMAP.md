# LunaTV Kotlin — дорожная карта

Единственный актуальный план развития ветки dev/kotlin. Другие ветки — только справочные исходники.
Состояния: [x] код внесён (не означает тест устройства); [ ] предстоит. Проверки CI и устройства фиксируются отдельно.
После каждого этапа обновляем этот файл, тесты, архитектурные решения и ограничения. Не объявляем функцию готовой без проверки её сценариев.

## 0. Основа и правила
- [x] Чистый Kotlin, Compose for TV, core/app, графитовая тема и приглушённый бирюзовый.
- [x] Навигация TV / Movies / Series / Settings, RU/DE/EN.
- [x] JDK 17, Gradle 8.9, AGP 8.7.3, Kotlin 2.0.21, compile/target 35, minSdk 24.
- [x] Пользователь подтвердил запуск оболочки после исправления окружения.
- [ ] Закрепить Gradle wrapper 8.9 в репозитории и инструкцию по JDK; не коммитить локальные пути.
- [ ] Проверка D-pad, Back, восстановления фокуса, 720p/1080p, Android TV 11 API 30 и API 36.
- [x] Схема Room v1 версионирована до первого изменения БД; добавлена явная миграция 1→2 с unit test сохранения источников/зашифрованных данных.
- Никаких APK в CI. Unit tests и компиляция; сборка/проверка устройства пользователем. Не менять main/dev/vod.
- Своя реализация; сравнивать Tiviate, Tuneline и Luna Java по каждому крупному этапу. Не копировать GPL-код/ресурсы без проверки лицензии и атрибуции.

## 1. Источники и хранение
- [x] UUID, Provider API, модели каталогов, курсоров и playback locator.
- [x] Room, AES-GCM Android Keystore, атомарное добавление/редактирование/удаление, DataStore.
- [x] Формы M3U URL, Xtream, Stalker, VPortal; полный URL Xtream, кабинетная ссылка VPortal.
- [x] Stalker MAC, serial, device ID 1/2, signature, login/password; User-Agent, EPG override/shift, выбор Live/VOD/Series.
- [ ] Проверить Keystore/сохранение/редактирование/удаление после перезапуска на Android TV 11.
- [ ] Проверка доступа, состояния unverified/verified/partial/error; отдельная регистрация и импорт, защита от устаревших задач.
- [ ] Активный источник, порядок, обновление, статус подписки, выбор нескольких включённых источников.
- [ ] M3U локальные файлы SAF, в будущем безопасный ввод с телефона.

## 2. Каркас приложения и настройки — текущий приоритет
- Визуальный стандарт OSD: Tiviate. Инфобаннер, нижний градиент, горизонтальные карточки с иконками и значениями, отдельная шкала времени, центральные ошибки. Свои Kotlin-компоненты и цвета Luna; не копировать GPL-код/ресурсы без отдельного решения.
- [x] Общая оболочка настроек: плейлисты, воспроизведение, телегид, внешний вид, пульт, запись/Timeshift, PIN, backup, о приложении.
- [x] DataStore playback preferences: профили буфера, формат картинки, качество, языки, fallback декодера.
- [ ] Единые настройки глобально и в OSD; без дублирующих хранилищ.
- [ ] Стартовый раздел, автозапуск последнего канала, настройки отображения, локализация.
- [x] Сохраняемые настройки OSD: время, непрозрачность, показ при запуске.
- [x] Базовый OSD тестового плеера: время, непрозрачность, показ при запуске, автоскрытие, Back, транспортные действия.
- [x] Информационная панель и карточки управления в компоновке Tiviate; часы, разрешение, шкала позиции, центральный статус/ошибки; OK/Down/Menu открывают карточки, Info — баннер.
- [ ] Реальные логотипы, номер/название, источник/группа, Now/Next EPG, FPS/аудио, дополнительные карточки, сортировка/скрытие, сохранение фокуса и прокрутки, полноценные пикеры. Реализовать по мере готовности функций, без фиктивных данных.
- [x] Компактная компоновка VOD по Tiviate, текстовые действия и общая интерактивная шкала.
- [ ] Реальные названия фильмов/эпизодов, выбор действий OSD, показ при zap, аппаратная проверка.
- [x] Базовая политика пульта: OK, стрелки, media keys, Back, seek только при поддержке; unit tests.
- [x] Пульт: короткие/долгие/двойные нажатия, переназначение Menu/Info/цветных/Audio/Subtitles, сброс, навигация при скрытом OSD; проверки устройств отдельно.
- [x] Категории будущих настроек отображать как ещё не реализованные, не как работающие функции.

## 3. Видеодвижок до подключения каталогов
- [x] PlaybackEngine / Media3 1.5.1, HLS/DASH/progressive, HTTP(S), request headers, SurfaceView.
- [x] Профили буферизации, ограничение высоты видео, предпочтения аудио/субтитров, decoder fallback.
- [x] Тест прямого потока без сохранения URL, состояния, пауза, seek, stop, освобождение при уходе.
- [ ] Проверить компиляцию экранов, затем реальный HLS, MPEG-TS, DASH, MP4, звук, поиск позиции, FIT/FILL/ZOOM.
- [x] Переиспользуемый VideoHost и базовый PlayerSurface для теста прямой ссылки; transport и OSD.
- [x] Полноэкранный маршрут без бокового меню для тестового потока; ошибки, retry, Back/Stop.
- [ ] Подключить этот маршрут к Live/VOD/Series/Archive, проверить на устройстве.
- [x] Controller сеанса: cancellation/generation, fresh resolve, до 5 повторов, VOD resume, live edge, без автоматического повтора 401/403; unit tests политики.
- [x] Unit tests контроллера с fake engine: повторный resolve, VOD resume, отказ 401/403, отмена retry и устаревшего resolver.
- [x] Watchdog: зависшая позиция 15 с, буферизация max(30 с, max buffer + 15 с), общие пять повторов с fresh resolve; пауза/подавление audio focus исключены, seek сбрасывает таймер.
- [ ] Сетевые/аппаратные интеграционные тесты watchdog/reconnect и смены источника; зависшее видео при движущемся аудиотаймере пока не обнаруживается.
- [ ] Настройки плеера применяются одинаково из меню и OSD; аудио/видео/текстовые дорожки, скорость VOD, субтитры, качество.
- [x] AFR: выключено по умолчанию, DataStore/настройки RU/DE/EN; 5 с стабильного объявленного FPS, только supportedModes того же разрешения, строгая целая кратность, сохранение исходного window preference.
- [ ] Аппаратная проверка AFR: 23.976/24/25/29.97/50/59.94, HDMI, отключение, выход/фон; неизвестный FPS не оценивается по кадрам.
- [x] Audio AUTO/PCM: AUTO оставляет passthrough по возможностям Media3/устройства, PCM исключает encoded sink/offload; DataStore и настройки RU/DE/EN.
- [ ] Реальные тесты HDMI, AC3/EAC3, stereo и смены аудиоустройства; PCM требует доступного MediaCodec-декодера.
- [x] Статистика: MIME, реальные имена декодеров, resolution, объявленные FPS/битрейт, buffer, dropped frames, audio sample rate/channels. Неизвестные данные не подменяются нулями; ошибки без URL/секретов.
- [ ] Проверка счётчиков/декодеров/битрейта на реальных потоках и TV; измеренный FPS, скорость загрузки и фактический HDMI audio route — последующие расширения.
- [x] Жизненный цикл тестового сеанса: stop при уходе в фон, освобождение движка, keep-screen-on, audio focus и media keys.
- [ ] MediaSession, системное управление воспроизведением, политика фонового режима.
- [ ] Отдельные сеансы для Multiview без конфликтов аудио и декодеров. Функции обозначать отдельно от моделей.
- Решение о дополнительных движках/FFmpeg только после измерений, лицензий и реальной необходимости.

## 4. M3U + Live TV
- [x] Сравнить три парсера; собственный потоковый M3U parser core, EXTINF/attributes/VLC/pipe headers/EPG/catchup metadata, пределы размера, cooperative cancellation и unit tests.
- [ ] Подключить HTTP/SAF транспорт: лимиты байтов, кодировка, таймауты/отмена чтения, стадия проверки/импорта без публикации неполного каталога.
- [ ] Room каталоги, стабильные ключи, индексированные выборки, миграции, batch, generation/snapshot, неполное обновление без потери старых данных.
- [ ] Live TV: группы, список каналов, preview, fullscreen, быстрый zap, favorites, история, поиск.
- [ ] Проверка больших плейлистов, памяти, времени старта, скролла, переключений на Android 11.

## 5. Xtream и VOD
- [ ] Авторизация/аккаунт, categories и Live, фильмы/сериалы, отложенная загрузка эпизодов.
- [ ] Постеры, метаданные, поиск, сортировка, resume, watch history, favorites, качество и свежие ссылки.
- [ ] Общая система синхронизации, выбор типов контента, ошибки и отмена.

## 6. Stalker
- [ ] Проверенные разрешённые порталы; identity и shared session, варианты endpoint, login/auth, токены, безопасный create_link.
- [ ] Live, VOD, series legacy/modern; каталог по страницам, ограниченный параллелизм, повторы только безопасных запросов, partial merge.
- [ ] Ленивая загрузка сезонов/эпизодов, fresh playback, не блокировать интерфейс полным импортом.
- [ ] Измерить большой каталог на реальном портале; целевые показатели установить по измерениям.

## 7. VPortal
- [ ] Перенос собственного протокола Java: авторизация, разделы, вложенные категории, lazy cursor, серверный поиск.
- [ ] Пагинация, устойчивые идентификаторы, метаданные, series/episodes, качество, свежие ссылки.
- [ ] Улучшить retry/resume, дубликаты, ограничения и частичный кеш; проверить реальные фильмы и сериалы.

## 8. Телегид, архив и организация
- [x] Первый реальный срез EPG: XMLTV plain/gzip, override или URL из M3U header, точный tvg-id, time shift, существующий GuideScreen, ограниченный кеш видимых каналов. [Обзор и ограничения](EPG_REVIEW.md).
- [x] Постоянный source-wide Room EPG cache в отдельной luna-epg.db, индексированный запрос видимых каналов, staging/atomic publish, ручное обновление, fallback на прежний snapshot и защита от частых retry. Основная luna.db v5 без изменений.
- [x] Автоматическое обновление в отдельной coroutine при STARTED lifecycle приложения; Now/Next в каталоге, preview и OSD, реальный телегид из fullscreen. Чтение опубликованного кеша без network/import mutex; отмена при смене каталога/уходе в фон.
- [x] XMLTV compatibility: простой внешний SYSTEM DTD в ограниченном ASCII-compatible prolog без загрузки; missing stop по следующему строго более позднему start того же канала (до 12 h); несколько URL из M3U header с first-feed-per-channel priority и атомарной публикацией.
- [x] Рабочий Settings → GUIDE: persistent DataStore prefs (auto, 1/3/6/12/24 h TTL, Now/Next, progress), выбор опубликованного M3U, last successful refresh, force refresh, подтверждаемая per-source очистка EPG, переход к настройкам плейлистов. Прогресс текущей передачи не связан с seek.
- [x] Settings → GUIDE → управление источниками XMLTV: per-M3U до 32 manual URLs, edit/remove/reorder, header-only/legacy fallback, DataStore ordered list, настройка до первого импорта, без invalidation каталога.
- [ ] Обновление при закрытом приложении (если потребуется), ручное сопоставление; аппаратные тесты.
- [ ] Архив/catchup, программы, resume, напоминания. Использовать общую шкалу PlaybackTimeline; отдельно согласовать абсолютные времена передачи, доступное окно и серверный seek.
- [ ] Пользовательские группы, сортировка, скрытие, переименование, номера, родительские ограничения.

## 9. Дополнительное воспроизведение и управление
- [ ] Timeshift с лимитом диска, DVR/расписание/хранилище, Multiview, PIN, резервное копирование/восстановление с защитой credentials.
- [ ] Безопасный локальный мини-сервер для настроек (отдельный проектный этап, opt-in, ограниченный доступ).
- [ ] Итоговая проверка производительности, памяти, восстановления, офлайн, сетевых сбоев, локализации, Android TV 11.
- Не включаем рекламу, аналитику, обязательную регистрацию, Plex/Jellyfin/Stremio или чужие сервисы без отдельного решения.

## Контрольные точки
- 7624026: CI success, исправление requestFocus() для Compose UI 1.7; запуск подтверждён пользователем.
- f3cfec8: CI success, базовый движок и модели настроек.
- 52d1eaf: CI success, экран настроек и тест потока; устройство не проверено.
- 688d919: CI success, постоянное меню настроек.
- cf2a606: CI success, VideoHost и базовый OSD; аппаратная проверка впереди.
- 9a0fedf: CI failure из-за разрешения плагина KSP; следующий коммит 1d3ed60 прошёл CI.

- 1d3ed60: полноэкранный маршрут, reconnect и безопасные статусы ошибок; тест устройства не выполнен.

- 69f40d1: визуальная компоновка OSD по Tiviate, собственные карточки Luna, базовые метаданные прямого потока; CI и устройство не подтверждены. Формат изображения в карточке временный для сеанса; глобальная синхронизация настроек, полная статистика и переключение дорожек предстоят.

## Уточнение визуального стандарта OSD по Tiviate
- [x] Эталонная ширина 960 dp, отступы 24 dp, 10 плиток на экран, высота 76 dp, радиус 10 dp, тонкая бирюзовая рамка фокуса, графитовые плитки, нижний градиент. Заглушка логотипа 88 dp до подключения каталога.
- [x] Код выбора реальных аудио/текстовых дорожек, отрисовки Media3 cues, модальных окон картинки/качества, общих настроек DataStore и базовой статистики FPS/кодеков/буфера.
- [x] Отдельная компактная панель VOD по Tiviate: заголовок теста, текстовые действия и интерактивная шкала.
- [ ] Сверить внешний вид на одном TV-устройстве с Tiviate, проверить scroll/focus после picker, все дорожки и субтитры, добавить метаданные/EPG и channel/guide/archive actions. Ручная дорожка пока в текущем подключении, после reconnect применяются языковые предпочтения. Качество — ограничение высоты, не точный выбор отдельного потока.
- 3bee234, efdfbe7, d524bdb: CI success. 064c647: ошибка импорта BorderStroke, исправлена. Последние изменения требуют повторного CI и проверки на устройстве.

## Общая шкала воспроизведения (Live/VOD/Series/Archive/Recording/Timeshift)
- [x] Отображение шкалы только при seekable=true и известной положительной длительности; текущая позиция, буфер, целевая позиция. Общий компонент для всех PlaybackKind; эпизоды используют VOD.
- [x] Стрелки при скрытом OSD открывают шкалу, в меню шкала доступна через D-pad. Короткое нажатие 10 сек., повтор с ускорением 30/60/180 сек.; OK применяет позицию, Back отменяет, без сетевого seek на каждом повторе. Границы 0..duration, OSD не скрывается во время выбора/фокуса.
- [x] Unit tests SeekPolicy, ограничений сеанса и неподдерживаемой перемотки.
- [ ] Аппаратная проверка коротких/длительных нажатий, фокуса и переподключения после seek; реальный архив, DVR и Timeshift ещё не реализованы. При подвижном live-окне необходимо учитывать сдвиг окна, отображение отставания и отдельный возврат к live edge. Добавить поддержку серверного seek для архивов, которым недостаточно обычной Media3 перемотки.
- 7b380d9: CI success, OSD и дорожки. c439b26: CI success, политика ускорения и обновление позиции. c8045ce: компактный VOD и общая шкала, CI ещё выполняется на момент записи.

## Проверка и watchdog — 2026-12-06
- HEAD до этапа: 49f17d1, CI [47594464203](https://github.com/ivzaislu/lunatv2/actions/runs/47594464203) success: компиляция и unit tests, без APK.
- Добавлены policy/unit tests и session tests: fresh resolve, resume, общий бюджет, пауза, stop. Переход Up с действий на общую шкалу задан явно; изменение доступности seek повторяет запрос фокуса.
- Сравнение: Luna Java dev/vod ProgressWatchdog; Tiviate feature/stalker-vod-series Recovery; Tuneline main FrameRate/PlayerController; для AFR дополнительно изучены Tiviate FrameRateMeter/RefreshRateTest (оценка timestamps, пока не перенесена в Luna). Tiviate/Tuneline LICENSE GPLv3: только анализ поведения, исходники/ресурсы не перенесены.
- CI этого этапа ожидает запуска; локально Java отсутствует, Git HTTPS недоступен. Аппаратные тесты Android TV 11/API 36 не выполнены.

## AFR — 2026-12-06
- Собственный Kotlin: DisplayCadence/StableCadence/DisplayPreferenceLease + Android DisplayRefresh; unit tests режимов, дробных частот, стабильности, восстановления/внешнего изменения/отключённого дисплея.
- Выход, stop, ON_STOP, dispose и отключение AFR восстанавливают прежний preferredDisplayModeId (0 означает прежний выбор системы). Android может отклонить запрос, success CI не подтверждает переключение HDMI.
- Справочные решения: Luna Java RefreshRatePolicy, Tuneline FrameRate, Tiviate Recovery и анализ лицензий на этапе watchdog. Код GPL не переносился. Android API: https://developer.android.com/reference/android/view/WindowManager.LayoutParams#preferredDisplayModeId
- CI watchdog 3e1437d: [47594840370](https://github.com/ivzaislu/lunatv2/actions/runs/47594840370) success (компиляция, unit tests). CI AFR и устройства пока не подтверждены.

## Аудиовыход — 2026-12-06
- AudioRenderers использует API Media3 1.5.1: AUTO не изменяет обнаружение возможностей подключённого выхода; PCM допускает в sink только audio/raw и отключает offload. Принудительный неподдерживаемый passthrough не предлагается.
- Выбор применяется при следующем запуске воспроизведения и сохраняется при reconnect (unit test). Изменение аудиовыхода внутри текущего сеанса и отдельный выбор HDMI-устройства пока не реализованы.
- Сравнены Luna Java IptvRenderersFactory/AudioOutputMode, Tiviate Media3Engine, Tuneline PlayerController. Собственный Kotlin, GPL-исходники не переносились. Сигнатуры проверены по официальным исходникам androidx/media tag 1.5.1.
- CI AFR b40c035: [47595074828](https://github.com/ivzaislu/lunatv2/actions/runs/47595074828) success: компиляция и unit tests. CI аудио и аппаратная проверка не подтверждены.

## Статистика — 2026-12-06
- Media3 AnalyticsListener получает имена декодеров текущего экземпляра; устаревшие callbacks отвергаются, stop/reconnect очищают данные. DecoderCounters.ensureUpdated перед чтением droppedBufferCount.
- FPS и video bitrate явно помечены как заявленные потоком, не измеренная скорость сети/рендера. Пустые метаданные скрыты; 0 dropped отображается только при наличии счётчиков.
- Поля и подписи локализованы RU/DE/EN. Источники сравнения: Tiviate Media3Engine (счётчики/битрейт), Tuneline PlayerController (format metadata), Luna Java TransferStats; своя реализация.
- Тест аудио исправлен в 3d2b0ed (PlaybackLaunch использует обычный конструктор); [CI 47595409677](https://github.com/ivzaislu/lunatv2/actions/runs/47595409677) success: компиляция и unit tests. Исходный a3f4913: failure только compileDebugUnitTestKotlin (copy). CI статистики 8de5ed4: [47595699741](https://github.com/ivzaislu/lunatv2/actions/runs/47595699741) success (компиляция и unit tests). Внешний вид статистики и аппаратные сценарии не подтверждены.

- Подтверждённое требование пользователя: канал из catch-up/архива, записи и seekable live использует ту же общую шкалу, что VOD/эпизоды. Обычный не-seekable live не получает фиктивную перемотку. При подключении провайдеров серверный архивный seek реализовать отдельно; название раздела «Каналы» не отключает timeline.

## Порядок VOD OSD и перемотка каналов — 2026-12-06
- По замечанию и скриншоту пользователя шкала перенесена над действиями для VOD и всех остальных seekable-сеансов. Порядок: заголовок/инфобаннер → шкала → действия. Up с действий на шкалу, Down со шкалы к действиям; Up на шкале сохраняет фокус.
- Режим теста раньше отображался кнопкой «TV/Movies» и по умолчанию LIVE. Теперь явный выбор «Режим просмотра: Прямой эфир/Видео», с подсказкой для фильмов/серий/записей. Тип по длительности/URL не угадываем: это могло бы ошибочно менять политику live retry/resume.
- Добавлен session test seek для каждого PlaybackKind: архив/catch-up, запись, seekable live и VOD, с отказом при seekable=false. Это не реализация archive/DVR.
- CI d1b5877: [47596002953](https://github.com/ivzaislu/lunatv2/actions/runs/47596002953) success: компиляция и unit tests, включая seek всех PlaybackKind. Скриншот показывает прежний порядок элементов; после изменения аппаратной проверки ещё не было.

## Итог проверки текущих этапов
| Изменение | Коммит | GitHub Actions | Устройство |
|---|---|---|---|
| Исходная общая шкала/OSD | 49f17d1 | 47594464203 success | До текущего этапа, версия по скриншоту не установлена |
| Watchdog + явный фокус | 3e1437d | 47594840370 success | Не проверено |
| AFR opt-in | b40c035 | 47595074828 success | Не проверено |
| AUTO/PCM, исправленный тест | 3d2b0ed | 47595409677 success | Не проверено |
| Статистика | 8de5ed4 | 47595699741 success | Не проверено |
| Шкала над действиями, выбор режима, seek всех типов | d1b5877 | 47596002953 success | Не проверено |

Задачи CI: :core:test :app:testDebugUnitTest, JDK 17 / Gradle 8.9, без APK. CI следующего документационного HEAD проверяется отдельно. Сравнение решений и ограничения: [PLAYBACK_REVIEW.md](PLAYBACK_REVIEW.md).
Следующая аппаратная проверка: D-pad/долгое удержание/OK/Back и picker focus; MP4/HLS/DASH; пауза и зависание/потеря сети; AFR HDMI и возврат режима; AUTO/PCM с AC3/EAC3/stereo на Android TV 11 API 30, затем API 36. APK в рамках этого сеанса не собирался.

## Пульт: базовое переназначение — 2026-12-06
- [x] Настройки → Пульт: Menu/Info, панель действий/информация/play-pause/статистика, DataStore, RU/DE/EN, сброс только назначений пульта.
- [x] Назначения работают на видео без открытого OSD; навигация, picker, preview seek, ожидание/ошибки защищены. Системные и транспортные клавиши не переназначаются.
- [ ] Удержание/двойные нажатия и дополнительные безопасные кнопки — следующий этап, базовое переназначение не означает их реализации.
- Unit tests: декодирование старых/повреждённых значений и запрет пользовательских действий поверх OSD/при ожидании. CI нового HEAD ожидается; исходный 3fe2e9f прошёл CI 47596319515.
- Пользователь сообщил о периодической проверке сборок и пульта на эмуляторе. Версия/API и результаты отдельных сценариев не указаны; это не подтверждает HDMI/AFR/звук на TV или новый этап.
- Сравнение: Luna Java RemoteBinding резервирует overlay navigation; Tiviate RemoteButtons предлагает short/double/hold и расширенные кнопки; Tuneline PlaybackDialogs отделяет модальные диалоги. В Luna собственная ограниченная Kotlin-реализация, GPL-код не переносится.

- CI 47434ce: failure из-за совпадения имени RemoteAction с прежней RemotePolicy; новая модель переименована в RemoteBindingAction. Повторный CI исправленного HEAD ожидается.

## Пульт: удержание и двойное нажатие — 2026-12-06
- [x] Menu/Info: отдельные назначения single/double/hold; дополнительные жесты по умолчанию не назначены. Сохранение и сброс всех шести назначений, RU/DE/EN.
- [x] Собственная RemoteGestures: hold 600 мс, double в пределах 300 мс после первого отпускания, single после окна double только если double настроен. Hold/double подавляют single, native repeats не повторяют действие.
- [x] Отмена отложенного действия при другой кнопке, открытии OSD/picker/seek, ожидании/ошибке, изменении настроек, уходе из плеера. KeyUp отменённого захваченного жеста поглощается.
- Unit tests границ, repeat, отмены, позднего второго нажатия, разных кнопок, независимости настроек. CI исходного 4275466: success 47597072912; CI нового этапа ожидается. Новый этап на эмуляторе/TV ещё не подтверждён.
- Справочные подходы Luna Java RemotePressState и ранее изученные Tiviate RemoteButtons, Tuneline PlaybackDialogs: раздельная классификация и защита модального управления. Код Kotlin свой, GPL не переносился.
- [ ] Дополнительные безопасные кнопки и аппаратные сценарии разных пультов, включая возврат фокуса окна.

## Пульт: дополнительные кнопки — 2026-12-06
- [x] Красная/зелёная/жёлтая/синяя, Audio и Subtitles: single/double/hold, сохранение, сброс, RU/DE/EN. Цвета по умолчанию NONE, Audio/Subtitles открывают реальные picker дорожек.
- [x] Новые назначаемые действия: Audio, Subtitles и отсутствие действия. Только на видео без OSD/picker/seek; Back/OK/D-pad, громкость, Home и транспортные клавиши не переназначаются.
- [x] Новое физическое KeyDown после потерянного KeyUp сбрасывает старый захват, чтобы первое нажатие после возврата фокуса не терялось.
- Unit tests defaults/старых значений, независимости жестов и кнопок, сброса без изменения playback preferences, разных цветных кнопок и повторного старта после cancel. Исходный HEAD 768851c: CI 47597574017 success; CI этого этапа ожидается, эмулятор/реальный пульт не проверены агентом.
- Сравнение: Tiviate RemoteButtons содержит цветные/Audio/Captions и более широкий набор; Luna Java RemoteBinding резервирует навигацию в overlay; Tuneline PlaybackDialogs разделяет AUDIO/SUBTITLES. Собственная Kotlin-реализация без переноса GPL-кода.
- [ ] Проверка реальных keycodes и доставки жестов на Android TV 11/API 30, API 36; пульты без этих кнопок продолжают использовать OSD.

## Скорость VOD/записей — 2026-12-06
- [x] Единая сохраняемая vodSpeed: настройки воспроизведения и picker OSD, 0.5/0.75/1/1.25/1.5/2×, RU/DE/EN. OSD показывает фактическое значение Media3.
- [x] Только VOD (включая эпизоды) и RECORDING при seekable, положительной известной длительности и COMMAND_SET_SPEED_AND_PITCH. Прямой эфир, TIMESHIFT и ARCHIVE в этом этапе остаются 1×; это не реализация архивов/DVR.
- [x] Session сохраняет выбранную скорость при паузе/retry и применяет после появления capability, новый сеанс начинает с текущих preferences. Повреждённые значения → 1×. При скорости !=1× AFR восстанавливает прежнее window preference, после возврата 1× снова ждёт стабильного FPS.
- Unit tests политики, AFR gate, позднего capability, паузы, reconnect и нового live-сеанса. CI исходного 09e13cd: 47644688775 success (после повтора загрузки KSP); CI этого этапа ожидается.
- Сравнение: Tiviate VodPlayerScreen и Tuneline PlaybackDialogs имеют picker скорости; в просмотренном Luna Java VodPlayerActivity speed control не найден. Собственный Kotlin, GPL-код не переносился. API проверено по androidx/media tag 1.5.1 Player.
- [ ] Реальные MP4/HLS/DASH, звук/субтитры, PCM/passthrough и возврат AFR на Android TV 11/API 30 и API 36. Периодические проверки пользователя на эмуляторе не подтверждают ещё этот этап.

## Дорожки после reconnect — 2026-12-06
- [x] Ручной выбор Audio/Subtitles и subtitle OFF сохраняется только в текущем PlaybackSession при retry. Новый start/stop сбрасывает выбор, Audio Auto возвращает языковые предпочтения.
- [x] Восстановление по уникальному семантическому TrackIdentity (язык, label, MIME, channels/sampleRate/roleFlags), без повторного использования group/index/epoch. Нет/несколько совпадений — выбор не угадывается; позднее появление списка обрабатывается.
- [x] selectTrack подтверждает принятие движком; stale/rejected choice не меняет remembered intent. OSD отмечает Audio Auto и subtitle OFF по реальным режимам, а не отсутствию выделенной дорожки.
- Unit tests семантики/неоднозначности, свежего epoch/reorder, late tracks, отсутствия override loop, subtitle OFF, Audio Auto, reject/stale и нового контента. Исходный 981d31e: CI 47645517256 success; CI этого этапа ожидается, реальные многодорожечные потоки ещё не проверены.
- Сравнение Luna Java PlaybackController, Tiviate Media3Engine, Tuneline PlayerController: overrides и языковые preferences; новая Kotlin-логика консервативной идентификации своя, GPL не переносился. Media3 API 1.5.1 TrackSelectionParameters.
- Глобальные языки не переписываются выбором конкретной дорожки. Полное live-изменение языковых preferences из OSD — отдельное продолжение.

- Дополнительная защита: неоднозначная identity в момент ручного выбора не запоминается вообще, даже если после reconnect останется один похожий вариант. Сам текущий ручной выбор разрешён; отдельный regression test.

## Языки: единые настройки и OSD — 2026-12-06
- [x] Audio/Subtitles picker → «Язык по умолчанию (сохраняется)»: те же audioLanguage/subtitleLanguage DataStore, что в настройках. Вложенное окно с возвратом Back к списку дорожек; RU/DE/EN.
- [x] Предпочтения применяются к текущему потоку и следующим reconnect без пересоздания плеера; AUTO очищает прежний language tag, subtitle OFF выключает тип и очищает cues.
- [x] Изменение языка сбрасывает ручную память только своего типа. Повторный выбор того же языка в OSD явно возвращает автоматический режим; повторное получение неизменившихся preferences из DataStore ручной выбор не сбрасывает.
- Unit tests pause/reconnect, сохранения другой manual track, AUTO/OFF, неизменившихся preferences, явного resetManual, изменения во время resolve и временного отказа engine. Исходный d08a3b6: CI 47655719533 success; CI этого этапа ожидается. Эмулятор/реальные дорожки ещё не проверены агентом.
- Сравнение Luna Java PlaybackController, Tiviate Media3Engine, Tuneline PlayerController: clearOverrides/type и preferred languages; своя Kotlin-связка controller/OSD, GPL не переносился. Media3 1.5.1 API TrackSelectionParameters.
- Предпочтение языка не гарантирует его наличие в потоке; fallback выполняет Media3. Полная унификация остальных playback-параметров остаётся отдельной задачей.

## Размер текстовых субтитров — 2026-12-06
- [x] Единый SubtitleTextSize в DataStore: 75/100/125/150%, настройки воспроизведения и Subtitles picker OSD → вложенное окно размера с возвратом Back.
- [x] VideoHost применяет размер к существующему SubtitleView, без пересоздания engine/сеанса. 100% оставляет встроенные в cues размеры, остальные пресеты отключают только embedded font sizes и масштабируют DEFAULT_TEXT_SIZE_FRACTION; цвета/позиционирование не переопределяются.
- [x] Старый/неизвестный сохранённый preset → NORMAL/100%; RU/DE/EN. Bitmap subtitles и текст, уже встроенный в видеокартинку, размером шрифта не меняются.
- Unit tests defaults/неизвестных значений, политики embedded font sizes, границ и относительного размера 720p/1080p, сохранения размера при других настройках и сброса playback defaults. Это не screenshot-тест: реальная отрисовка/фокус ещё не проверены.
- Исходный HEAD 39f6895: CI 47656793999 success; CI этого этапа ожидается. APK не собирается.
- Сравнение: Tuneline PlaybackDialogs имеет subtitle scale picker, в просмотренном Luna Java PlaybackController отдельная настройка размера не найдена; Tiviate VideoSurface ориентируется на системное оформление captions. Реализация Kotlin своя, GPL не переносился. API: androidx/media 1.5.1 SubtitleView.
- [ ] Проверить SRT/WebVTT/TTML, переносы, 720p/1080p, embedded font sizes, bitmap cues, паузу/reconnect и фокус на Android TV 11/API 30 и API 36.

## M3U: потоковый разбор — 2026-12-06
- [x] M3uParser в core принимает caller-owned Reader и staging callback; без сети, Room и Android. UTF-8 декодирует будущий транспорт, parser удаляет BOM и принимает CR/LF/CRLF.
- [x] EXTINF с одинарными/двойными кавычками, escaped quotes, запятыми и пробелами вокруг =; группы/логотипы/tvg-id/name/chno, 32 уникальных EPG URL, относительные HTTP(S) ссылки от конечного URL плейлиста. Абсолютные HTTP(S) URL без EXTINF допустимы; пустое название требует локализованного fallback в будущем UI, URL в название не переносится.
- [x] Headers: global attrs < entry attrs < EXTVLCOPT < pipe. Разрешены User-Agent/Referer/Origin/Cookie/Authorization (последние через pipe, Cookie также VLC). Header injection/control chars отклоняются, заголовки не переходят к следующей записи. Неизвестный pipe header/HTTP option и EXTHTTP/KODIPROP отмечают запись неподдерживаемой; её нельзя считать доступной.
- [x] Catchup attributes сохраняются только как метаданные/template; 0 дней не наследует положительное число. Нет resolver/seek/Timeshift/DVR и обещания архива. Дубликаты сохраняются для последующей идентификации в импорте.
- [x] Лимиты по умолчанию: 16 384 символа строки, 32 Mi символов всего, 100 000 entries, 64 attributes/строку. Это ограничения decoded characters; байты/декомпрессия/HTTP отдельно. Превышение, HLS tags или I/O завершают parse исключением, не truncated success.
- Unit tests: malformed/input HTML/HLS, BOM/CRLF/relative, quoted attrs/title injection, header precedence/изоляция/CRLF, unsupported DRM/EXTHTTP, metadata/zero days, bare URLs, лимиты, cancellation, ownership, sanitized I/O и 10k callback import.
- Callback output — только staging до успешного EOF; HLS tag может встретиться поздно. Нынешний этап не меняет каталог на устройстве. Reader не закрывается parser, ответственность у загрузчика.
- Сравнение Luna Java M3uParser (HLS/relative/header metadata), Tiviate core M3uParser (stream callbacks, attr syntax), Tuneline M3uParser (VLC/pipe/EXTHTTP/DRM). Собственный Kotlin; GPL исходники не переносились. EXTHTTP JSON/DRM пока намеренно не реализованы.
- Исходный HEAD 291706d: CI 47657682545 success; CI этого этапа ожидается. APK не собирается; реальные плейлисты/Android TV ещё не проверены.

## M3U: HTTP-загрузка — 2026-12-06
- [x] M3uHttpLoader core поверх существующего OkHttp 4.12.0: blocking single-use operation с явным cancel(), реальным Call.cancel, закрытием reader/response. Вызывать на IO-потоке; будущий UI/coroutine adapter обязан связать отмену job с operation.cancel().
- [x] Таймауты по умолчанию connect 15 с/read 20 с/общий бюджет 60 с на цепочку redirect+parse. До пяти переходов; запрещён HTTPS→HTTP, user-info/fragment. Authorization/Cookie/Referer/Origin/custom UA передаются только пока origin не менялся, обратно не восстанавливаются. Общая CookieJar/authenticator не используются.
- [x] По 32 MiB на body bytes до и после gzip, независимо от parser character limits; Content-Length и chunked читаются с ограничителем. Gzip по Content-Encoding или magic, UTF-8 по умолчанию либо charset из Content-Type, malformed decoding не заменяется молча. Response abort перед close исключает дренирование непрочитанного большого тела.
- [x] HTTP ошибки/HTML/HLS/empty playlist/обрыв/лимиты не возвращают успешный import. Исключения source не содержат URL/body/headers/cause; staging callback failures не маскируются как ошибки плейлиста.
- MockWebServer test-only 4.12.0: same-origin/final base URL, cross-origin и возврат назад, gzip/распаковка, byte limits/chunked, HTTP401/403/429/500, charset/malformed UTF8/HTML/HLS/empty, redirects, cancel blocked request, timeout/disconnect, staging failure и redaction.
- Исходный HEAD 244f264: CI 47658723890 success; CI этого этапа ожидается. APK не собирается. Реальные серверы/Android TV не проверены агентом.
- Сравнение Luna Java PlaylistClient (ручные redirect/ограничение/read-timeouts), Tiviate PlaylistSyncer (stream→writer), Tuneline M3uClient (await/gzip/generations). Собственная Kotlin-реализация; GPL не переносился. Runtime зависимостей не добавлено; MockWebServer добавлен только для unit tests.
- [ ] Подключить coroutine/UI источник, SAF, проверку доступа/прогресс/поколения Room и публикацию staging после полного успеха. Сейчас загрузчик не изменяет каталог приложения, catch-up/DVR не реализуются.

- Дополнительная защита полной синхронизации: только HTTP 200 без Content-Range; HTTP 206/Content-Range отклоняется как PARTIAL_RESPONSE до callback, запрос использует Cache-Control:no-cache. Отдельный integration unit test валидного, но частичного M3U фрагмента.

## M3U: проверка сохранённого источника — 2026-12-06
- [x] Settings → Playlists → сохранённый M3U → «Проверить M3U» / отмена. Проверка читает полный список через существующий HTTP loader, показывает checking/verified/partial/error; отсутствие результата означает unverified.
- [x] verified означает только успешное чтение непустого M3U до EOF; partial — есть принятые записи и пропуски/неподдерживаемые записи. HTTP 206/обрыв/поздняя ошибка не становятся partial success. Количество записей не доказывает доступность потоков.
- [x] Coroutine adapter выполняет blocking read на IO, связывает отмену с operation.cancel до запуска worker. Единственная активная проверка, поколения защищают от поздних результатов. Уход с экрана/CRUD отменяют запрос; изменение/удаление сбрасывают результат источника.
- [x] Открытие сохранённых AES-GCM данных через SourceRepository; User-Agent передаётся явно. UI содержит только счётчики и локализованные enum-ошибки RU/DE/EN; URL/credentials/HTTP body не сохраняются в статусе.
- Результаты существуют в памяти ViewModel до перезапуска, Room v1 не меняется. Никакого импорта, открытия каналов, проверки EPG/подписки/архива; остальные провайдеры остаются unverified. Регистрация и импорт по-прежнему раздельны.
- Unit tests: полное/partial чтение, invalidation, late completion нового поколения, отмена во время чтения saved connection, missing storage, безопасные ошибки 401/206, неподдерживаемый тип, отмена до запуска worker и прерывание блокирующей операции.
- Сравнение Luna Java SourceService (проверка текущей конфигурации перед публикацией), Tiviate PlaylistSyncer (access ≠ законченный каталог), Tuneline M3uClient.login/syncCatalog (разделение проверки и импорта). Собственный Kotlin, GPL-код не переносился.
- Исходный HEAD 2ed956d: CI 47660222010 success. CI нового этапа проверяется после push; APK не собирается. Реальные серверы, UI/фокус/отмена на API 30 и API 36 агентом не проверены.
- [ ] Далее: версионировать Room schema v1, затем staging generations и атомарная публикация M3U-каталога. Сохранение статусов и проверки Xtream/Stalker/VPortal — отдельные этапы.

## Подготовка атомарного M3U-каталога — 2026-12-06
- Текущий 4e7159d подтверждён CI 47662054420 success. Перед изменением Room v1 CI экспортирует её фактическую схему для фиксации baseline; версия БД пока не изменена.
- Следующий коммит должен сохранить этот baseline, добавить явную миграцию без удаления источников и проверить публикацию/откат snapshot. APK не собирается; это ещё не импорт и не проверка устройства.
- [x] Схема v1 получена из успешного CI 47663139910, сохранена с identity hash d1c8cfd195746ce324bfffa70a16f0b0. CI проверяет отсутствие незакоммиченных изменений/новых схем. Миграция будет отдельным коммитом.

## M3U: атомарный каталог — 2026-12-06
- [x] Room v2: catalog_runs с указателем опубликованного поколения, catalog_entries с ключом sourceId/generation/ordinal. Явная 1→2 migration добавляет только новые таблицы, без destructive fallback и без изменения sources/connections.
- [x] Импорт сохранённого M3U отдельной кнопкой в Settings → Playlists; проверка и импорт используют одну отменяемую задачу UI. Сохранённые счётчики видны после перезапуска, временный результат проверки по-прежнему не сохраняется.
- [x] IO loader → AES-GCM → партии до 100 entries в staging. Только успешный полный EOF с ненулевым числом записей переключает поколение и удаляет прежнее в одной Room-транзакции. При parse/HTTP/storage failure/cancel прежний каталог остаётся; 206/поздний HLS не публикуются.
- [x] Каждый batch и commit проверяют актуальное поколение, исходную SourceRow и точные encrypted connection nonce/ciphertext. Новая задача, edit/delete не могут получить старый результат. Edit атомарно очищает derived-каталог (нужен повторный импорт), delete использует FK cascade.
- [x] Stream/logo/guide URL, request headers, атрибуты и catch-up metadata находятся внутри версионированного зашифрованного JSON. AAD включает отдельный namespace, sourceId, generation и ordinal; header имеет отдельный AAD. Дубликаты сохраняются по порядку, без преждевременной классификации URL как VOD.
- Лимиты staging: 100k entries, 256 KiB encrypted payload на запись/header, 128 MiB ciphertext на поколение; HTTP/parser limits остаются прежними. In-memory buffer ограничен 100 entries. Неполная загрузка не стирает прежний каталог; crash leftovers невидимы и чистятся при следующем импорте источника.
- Robolectric/JVM tests (API 30 model): реальная Room migration от сохранённой v1, reopen, paging, невидимость staging, commit rollback/cancel, superseded generation, changed connection/delete, размер/порядок/count consistency. MockWebServer→loader→Room проверяет успех через границу batch, дубликаты, поздний HLS и отмену блокирующего HTTP. Test codec заменяет только Keystore: реальный Android AES/аппаратная скорость этим не подтверждены.
- Собственная Kotlin-реализация. Сравнение Luna Java ChannelDb (transaction/current connection), Tiviate PlaylistSyncer (bounded writer/stale cleanup), Tuneline SyncManager (generation/complete-sync cleanup); GPL-код не переносился.
- Baseline 2be03e9: CI 47663554852 success. CI v2 и новой схемы проверяется после push; APK не собирается. Устройство/миграция установленного приложения/пульт ещё не проверены агентом.
- [ ] Следом: читать страницы опубликованного каталога, показать группы/каналы, стабильные IDs и открыть существующий плеер с сохранёнными headers. Пока импорт не создаёт рабочий экран каналов, не проверяет каждый stream, не запускает EPG/архив/Timeshift и не включает Xtream/Stalker/VPortal.

- Schema v2 сгенерирована KSP (identity ae9f82e915affe881aa09a1a7a7c1f2a) и сохранена. Первый CI 47664139810 остановился на устаревшем вызове cipher в header writer; вызов исправлен на общий seam seal. Тесты app в том прогоне не запускались, итоговый CI проверяется отдельно.

## TV: группы, каналы и запуск M3U — 2026-12-06
- [x] Раздел TV показывает включённые M3U-источники с loadLive и опубликованным каталогом. Выбор источника, «Все каналы»/группы/«Без группы», страницы по 50 записей, безопасные пустое/ошибочное состояния и переход в настройки плейлистов. RU/DE/EN.
- [x] CatalogReader читает опубликованные ciphertext rows по 100, расшифровывает на IO, строит transient metadata index (название/номер/группа/ordinal/hashed keys). URL/headers не остаются в UI/index; schema v2 без изменений. Для построения групп требуется полный потоковый scan, не SQL paging по открытым названиям; на больших списках аппаратную скорость AES ещё нужно проверить.
- [x] Stable ID scoped source: уникальный tvg-id приоритетен; иначе SHA-256 URL+canonical headers. Коллизии tvg-id/URL различаются stream digest/title/group/number и occurrence для полностью одинаковых записей. Дубликаты сохраняются. Одинаковые повторения без различимых признаков не получают выдуманной независимой идентичности; rotation URL/headers без уникального tvg-id может сменить ID.
- [x] Навигационная ссылка содержит только sourceId/generation/ordinal/stableId. Resolver на каждое подключение/retry заново проверяет enabled/loadLive/M3U и published generation, читает текущую запись и расшифровывает headers. Старая ссылка после замены каталога отклоняется, ordinal не переносится на новый список. Entry User-Agent приоритетен, иначе используется UA сохранённого источника.
- [x] PlaybackRequest LIVE использует существующий PlaybackSession/Media3; реальные title/source/number передаются в OSD через transient PlaybackInfo. Шкала выше карточек и фактическая capability seek сохраняются. M3U catch-up metadata не включает архив/Timeshift; VOD-классификация по URL не добавлена.
- [x] Plain CatalogBrowser controller защищён epoch/cancel, помнит источник/группу/страницу/фокус в ViewModel. Уход отменяет загрузку/ожидающий launch; возврат из плеера восстанавливает строку и прокрутку. Смена группы/страницы сбрасывает строку; новая generation пытается найти прежний stableId. Фокус UI требует проверки пультом.
- Unit tests core: stable identities/reorder/token rotation, коллизии/дубликаты, группы/paging/отмена, header canonicalization, unsafe URLs. Controller: stale async loads, отключённый источник, возврат из плеера, новая generation и восстановление stable focus, ошибки/отмена при уходе. Robolectric API 30: чтение через границу страниц, staging invisible, свежий resolve и headers/UA, disabled/loadLive/stale generation, corrupted payload/unsafe headers и безопасные ошибки. Это не физический TV/сетевой playback test.
- Сравнение Luna Java ChannelDb (source/channel key, группы), Tiviate ChannelRepository (category/paging/duplicates), Tuneline TvViewModel (playlist/group + fresh live resolver). Собственная Kotlin-реализация; GPL-код/ресурсы не переносились. Новых runtime зависимостей/миграций нет.
- Исходный HEAD 64da5de: CI 47664482664 success. CI этого этапа проверяется после push, APK не собирается. Реальные M3U/headers, Keystore, D-pad/Back/focus и воспроизведение на Android TV 11/API30 и API36 агентом не проверены.
- [ ] Далее: аппаратная проверка полного пути import → TV → play → Back, затем переключение каналов в плеере/быстрый список, поиск/избранное и дальнейшие провайдеры. История/PIN/EPG/архив не подразумеваются текущим списком.


## Временный приоритет: каркас TV/VOD и дизайн-система
- [x] Предварительная сине-графитовая палитра по мотивам TiviMate, общие размеры оболочки.
- [x] TV: существующий M3U-каталог и запуск сохранены; панель информации при достаточной ширине, честные заглушки preview/EPG.
- [x] Общий экран Movies/Series: категории, адаптивная сетка, карточка, выбор сезона, эпизоды в debug-демо. В release нет вымышленных каталогов. Демо без сети/хранения/воспроизведения.
- [x] Core: VodKey scoped source/kind/id; раздельные provider metadata/enrichment, типизированные external IDs, интерфейс будущего metadata repository; TMDB API не подключён.
- [ ] Реальные универсальные Live/VOD repositories, поиск/история/избранное, сортировка, EPG и preview; отдельные провайдеры после каркаса. TMDB: matching, кеш, язык, ключ и атрибуция отдельным этапом.
- [ ] CI и аппаратная проверка: Android TV 11, 720p/1080p, D-pad/Back/focus, большие каталоги. Исходный CI 0574f8a: app 51/52, CatalogReaderTest failure; причина не подтверждена, этот этап не скрывает ошибку.

- CI каркаса 7a2aeb1: run 47670870438, попытка 1 остановилась до компиляции из-за недоступного KSP plugin marker 2.0.21-1.0.28. Повторный запуск запрошен без смены версий. Для старого CatalogReaderTest уточнён контракт: stacktrace recovery корутин может добавить безопасную копию исключения; проверяется вся цепочка и отсутствие исходных секретов. Это гипотеза причины прежнего падения, не подтверждение исправления. В app unit tests включён полный формат ошибок для диагностики.


## Общий VOD-контракт и навигация
- Baseline 0d284b1: CI 47671313049 success (компиляция, unit tests, Room schema). Android TV не проверен агентом.
- [x] VodCatalogRepository: source-scoped категории, cursor pages, details, сезоны, страницы эпизодов; проверки source/kind/identity/parent/season. Unit tests на чужие записи и дубли.
- [x] DemoVodRepository вынесен из Compose; только debuggable opt-in, 36 условных позиций и две страницы эпизодов, без сети/хранилища/локаторов. VodCatalog и VodDetails используют общий контракт, состояния loading/error/empty/retry, пагинацию, возврат к карточке. Кнопки playback неактивны без callback.
- [x] Настройки TMDB обозначены как planned, без ключей и API. RU/DE/EN.
- [ ] Реальные адаптеры Provider, источник/агрегация, поиск/история/избранное, изображения и TMDB matching/cache; аппаратная проверка D-pad, размеров и восстановления фокуса. CI нового коммита отдельно.


## Общий artwork pipeline — логотипы и VOD
- Baseline 44ae55b: CI 47672161798 success. Аппаратной проверки нет.
- [x] ArtworkPolicy, отдельный OkHttp transport, ограниченное декодирование bitmap, memory LRU 16 MiB / TTL 15 min, максимум 3 одновременных загрузки, отмена при уходе из composition. HTTP(S) без user-info, fragments, redirects, provider cookies/headers. Не хранить URL/битмапы на диске; 4 MiB response, 24 MP/8192 side source, sampled decode.
- [x] M3U logos из encrypted published row по требованию; stale generation не разрешается. Общий ArtworkImage в TV rows и VOD posters/backdrops/episodes, fallback provider image после неудачи enrichment. Demo по-прежнему без сетевых URL.
- [x] Unit tests URL/limits, MockWebServer transport, CatalogReader logo generation. CI нового коммита отдельно.
- [ ] Проверка реальных логотипов и аппаратного decode/памяти; SVG, редиректы, авторизованные картинки, устойчивый disk cache (только после privacy design), TMDB API/matching — отдельно. Следом поиск/сортировка и каркас favorites/history.


## Поиск и сортировка каталогов TV/VOD
- [x] Общие CatalogQuery/VodQuery и правила поиска/сортировки. TV: поиск по названию/номеру в выбранной группе всего M3U-индекса, порядок источника/А–Я/Я–А, reset, результаты до pagination, сортировка на Default dispatcher, отмена и epoch. VOD: search/title/original/year/rating order, фильтр года, контракт queryPage до pagination и capability gating. Реализовано только в DemoVodRepository, реальные VOD adapters не подключены.
- [x] Общая форма поиска с явным Apply, RU/DE/EN; категории и сброс, empty state без вымышленных результатов. Unit tests на полный индекс и порядок. UI/IME/D-pad на ТВ и CI нового этапа отдельно.
- [ ] Следом favorites/history models and storage. Серверный поиск, глобальный поиск всех источников и locale collation — позже.

- Baseline artwork af7ff3a: CI 47672793257 success; аппаратная проверка не выполнена.


## Пользовательская библиотека — первый рабочий срез
- Baseline 5e038ce: CI 47673179240 success.
- [x] LibraryKey/LibraryItem/WatchProgress, source-scoped stable ID, независимость от TMDB, URL и generation. Room 2→3, library_entries, encrypted id/title/progress, FK cascade, bounded 500 favorites/200 history, independent flags. Схема 3 рассчитана по identity algorithm Room; исходный hash v2 воспроизведён, CI обязан подтвердить новый schema export.
- [x] Favorites/History sections, add/remove selected M3U channel, remove individual entries/confirm clear history, live playback from saved reference via fresh published index. История только после PLAYING; test stream без LibraryItem не записывается. RU/DE/EN.
- [x] Общий optional LibraryItem в PlaybackLaunch, HistoryTracker и VOD resume policy. Реальный VOD ещё не подключён; debug demo не пишет библиотеку. Resume launch и VOD favorites wiring — после реального provider integration, не выдавать за готовые функции.
- [ ] CI, migration/Keystore/device validation, rail sizing and focus on 720p/1080p, performance on big playlists. Следом EPG skeleton.


## EPG skeleton
- Baseline 4fe577f: CI 47674391278 success, включая Room schema/migrations.
- [x] GuideRepository/GuideChannelKey/GuideProgramme/GuideWindow, UTC timestamps, half-open intervals, overlap clipping and explicit gaps, current/next and tests. Archive capability is false by default.
- [x] TV guide opens from current M3U page, timeline two-hour window, previous/next day (±7), current slot, vertical channels and proportional programme cells, detail panel, D-pad focus/Back, real Watch live action. Production missing EPG shown honestly; explicit debug fixture only. RU/DE/EN.
- [ ] XMLTV parser/import/matching and per-provider EPG integration, real archive capability/resolution, cross-page guide navigation, hardware D-pad/layout checks. Next: preview and zap design. CI new commit pending.


## Preview / Live Zap
- EPG 3f98560 CI 47675029007: compiled, 19 Robolectric tests failed fetching Android 11 instrumented Maven artifact; attempt 2 success, no test bypass.
- [x] One PlaybackOwner at LunaApp, explicit live preview with sound, same session and stream promoted to fullscreen; release on exit/stop, preview not recorded in history. Surface detach checks ownership. No parallel player or speculative stream prefetch.
- [x] LiveZap snapshot of selected page (max 50), CHANNEL_UP/DOWN or left/right outside OSD options (seek takes precedence when available), boundary stops, fresh resolver, latest playback settings, stable focus on return. Media3 still recreates ExoPlayer sequentially on different stream to isolate HTTP headers and renderer settings.
- [ ] Hardware preview surface transfer, audio focus, D-pad, connection limits and actual zap latency; cross-page zap, preview from favorites/EPG, settings for zap/preview, optimized ExoPlayer reuse only after measurements. CI new commit pending.

- [x] PlaybackOwner tests cover preview promotion, no preview history, adjacent zap and generation change (fake engine, Robolectric API 30). Actual device still unverified.


## UI correction after Android Studio screenshot
- User requested sliding main navigation, not permanent rail. MainMenu is a modal left drawer, hidden by default; Menu button/remote MENU or left from explicit category edge opens it; Right/Back dismisses. Selection closes it, same section retains its state. Catalog composition remains in place. Small top header replaces permanent sidebar.
- Rectangular shared ButtonShape and PosterShape, smaller buttons, single scrolling VOD toolbar, stable title height and focused poster border. Guide/channel buttons use common shape. Category lists stay visible for now (not main navigation).
- CI 00b0668 run 47675690691 compile error CatalogScreen nested BoxWithConstraints receiver maxWidth: fixed by capturing wideLayout before Row. New CI pending. Drawer focus/animation and layout require emulator/TV review.


## Sliding settings and VOD categories
- Baseline b15ab49: CI 47676574332 success.
- Settings opens modal right panel from main menu/header/hardware SETTINGS or configurable SETTINGS remote action, including player; root and nested settings/source forms share the panel, no section change. Back traverses subpages then closes. Existing OSD OPTIONS remains separate.
- Movies/Series: full-width grid, categories modal left; left from first grid column opens categories, left again on category opens main menu; choose category closes drawer. No fixed sidebar. Selected category in toolbar, year/rating line. Underlying screens remain composed during panels.
- [ ] Hardware focus, remote gestures, IME in dialogs, 720p/1080p layout; VOD info panel and further visual tuning. CI pending.


## Continuous VOD grid and details
- Fixed b82e092 CI compile error in SidePanel: content is ColumnScope receiver.
- VOD vertical continuous grid, append provider cursor pages on approaching last two rows; retry without discarding loaded content, deduplicate across pages, stop repeated/empty cursors. No manual catalog page buttons. Episode pagination still explicit.
- Settings Appearance: persisted 5–8 posters per row, default 8 per current preference. Poster metadata and hero backdrop, horizontal season/episode cards, original title/cast when available. No fake playback or TMDB integration.
- Restore catalog grid state and focused stable key when leaving details; don't request focus on append. Dialog and across-section restoration require further hardware validation. New CI pending.
- Next: Live group drawer, additional focus persistence, compact actions, actual resume/favorite wiring after provider integration.

## Unified left navigation and continuous episodes / TV
- Baseline 4439a98 CI success. One fixed-width left drawer, categories replaced by main menu on second Left; Right/Back returns one level, no separate dialog or two visible columns. Live groups use same drawer.
- Removed visible catalog/episode page controls and Back buttons from VOD details, search, guide. Episode cursor feed auto-appends horizontally. TV exposes full local filtered list lazily, retains internal 50-row slices for EPG and bounded zap snapshot around selected item. Settings forms retain explicit cancel/back for now.
- New CI and hardware focus/scroll testing pending.
- Settings root subpage Back controls and appearance Back removed; hardware Back handled by settings panel. Hero accepts focus after removing VOD detail Back; series hero reduced to 84dp poster to leave space for episode rail.

## Compact controls and focus correction
- Baseline a7c013b CI 47682375485 success.
- Explicit D-pad up/down focus links hero → selected season → episode rail; episode Up returns to selected season, season Left/Right moves normally and OK changes season. Focus requesters only exposed when target rows loaded. User reported inaccessible season row on emulator; device recheck required.
- Compact accessible menu/settings/search/sort/reset actions. VOD session memory retains category/query, loaded feed, grid and stable focused key across section transitions and recent category changes; bounded two sessions, three views per session, large inactive feeds (>2000 items) dropped. No persistence of content across process restart. Removed shell's repeated focus-to-menu on section/player exit.
- CI pending; remaining: hardware focus verification, modal return/fallback and detailed appearance settings.
- FocusReturn tracks actual focused browse buttons/cards, captures on modal open and restores on same-section modal close once the original window regains focus. Disposed targets and section changes are ignored. Added unit tests for capture/consume and invalidation. Fullscreen player remains under its own focus handling.

## Settings panel refinement
- Baseline c670f6e: CI 47683281512 success. Right drawer stays modal, width 380dp capped by viewport, header shows current subsection. Root lists implemented settings separately from disabled planned features. Returning to root restores previous row. Playback parameters have explicit inline choices, grouped video/audio/advanced/OSD, reset confirmation preserves remote bindings. Remote editor groups gestures by physical button, explicit choices and reset confirmation. Appearance persists poster density, year/rating visibility in VOD grid, channel logo visibility in TV; hiding logos avoids loading them. Existing defaults and DataStore key retained. Source list uses compact expandable rows. No provider, TMDB or Room changes. Hardware focus/layout and CI pending.

## Context actions, preview preference and library UI
- Baseline e63194f CI 47684208860 success. ConfirmPress handles completed native D-pad center/Enter/Button A gestures with 600 ms hold threshold, ignores repeats and canceled/orphan keyup; one short open OR one context action. Focus/window loss cancels. Context actions open modal right SidePanel and restore surviving focus after dismissal. TV actions: watch, preview/stop (when enabled), favorite toggle, guide. VOD: info, year filter when supported, watch only with actual callback; no demo persistence or invented playback. Appearance previewEnabled persisted; off stops preview/cancels pending launch and hides right preview area; manual-only preview retained. Favorites/history filter by media kind, show saved timestamp and available VOD progress, use compact rows and context actions. Clearing history still requires confirmation. No Room schema, provider or TMDB changes. CI/hardware validation pending.


## Live TV / player OSD revision
- Baseline a5a30dd CI 47685163869 success. Existing audio/subtitle track, preferred language, subtitle size, picture, quality, transport, speed, seek and recovery functions retained. Compact info OSD, horizontally scrollable fixed-width expanded actions, right slide-out track/picture/quality/speed pickers; VOD shows remaining time. Settings, channel list, guide, last channel, favorites and reconnect actions available when supported. Statistics groups actual available decoder/format/buffer/drop metrics; display refresh read from Android, AFR preference and retry attempt shown separately. No inferred measured FPS/network throughput.
- Single live playback owner; active filtered list snapshot up to 100k lightweight refs (no URLs); zap across previous 50-row boundaries; last channel toggles within fullscreen session, not across restarts. Library launch builds fresh source-wide queue. Fullscreen left panel replaces channels/groups/main inside one window; group choices limited to channels present in active filtered snapshot. Up or configurable CHANNEL_LIST opens list; configurable GUIDE/LAST_CHANNEL, existing remote mappings retained. Main selection exits player except Settings. No concurrent player or speculative prefetch.
- Guide overlays current video with modal grid, moves information to top and draws current-time line; continuous vertical list, 50-channel schedule requests (25-channel stride), time arrows/edge movement across day boundaries. Actual EPG/XMLTV and archive remain unconnected; explicit debug fixture only. No second preview surface inside guide.
- Appearance persists OFF/MANUAL/AUTOMATIC preview (legacy boolean honored, default manual), 1/1.5/2 s debounce; cancels pending automatic work on focus/window/filter/modal changes, explicit stop suppresses until another channel is focused. Channel list compact, favorite star, numbers optional, OSD clock and technical badges optional. Single preview session; no automatic extra connections in manual default. Tests for legacy preferences, zap boundary and last channel.
- Pending: CI for new revision, actual TV/SurfaceView/dialog/focus validation, real EPG now/next/logos in OSD, archive availability, next/previous VOD episodes/resume wiring and TMDB/provider integration. Live group browsing across groups excluded by original filter remains a follow-up. OSD order customization and measured FPS/network telemetry not implemented. No Room or Media3 engine changes.

## Source-wide player groups and configurable OSD
- Baseline ab217ab CI 47686870281 success. LiveZap retains active view plus lightweight full-source snapshot from the same generation. Fullscreen group selection replaces only navigation queue; playback stays active until channel selection. Choosing same playing channel in new queue does not reconnect; other groups replace zap scope. Last channel returns to previous queue. Browser callback restores selected stable ID, moving to channel group/resetting query if outside active filtered list. Stale source/generation still rejected by catalog resolver; source-wide means same source, not other playlists.
- Appearance > OSD buttons: shared saved stable-ID order and optional visibility for Live and VOD, available actions only. Transport, Stop, Settings (when offered) cannot be hidden. Explicit move up/down and reset confirmation; no fake unsupported buttons. DataStore keys added, defaults preserve previous layout. Back can dismiss statistics when no other player layer is open. Focus restoration retries across frames; device tests pending.
- Added tests for queue switch without reconnect, previous channel and OSD layout normalization/order. No real EPG/VOD providers, no measured FPS/network telemetry or device validation yet. CI pending.

## Measured player telemetry and artwork
- Baseline 2964497 CI 47687425991 success. Media3 decoder rendered output counter sampled over monotonic wall time (minimum 1 s); paused/no surface/no decoder or counter replacement clears FPS sample. This is renderer output rate, not measured HDMI/display presentation FPS or declared stream frame rate. Per-player HTTP TransferListener accumulates received payload bytes atomically, samples wall-time rate including idle intervals; not link capacity or provider video bitrate. Media3 bandwidth estimate labeled separately. Total bytes count current connection only; counters reset on every player disposal/retry, old transfer callbacks remain isolated. Existing 300 ms session refresh reused; no independent polling threads, logging of stream URLs or new network calls for telemetry. CounterRate tests cover irregular sampling/reset/zero.
- OSD and fullscreen channel list resolve real logos by current generation from encrypted CatalogReader; reuse 128 px shared artwork cache, honor logo visibility, fallback glyph/blank. No URLs stored in queue. Clock polling disabled when clock hidden. No DB or engine transport/recovery policy change. Actual throughput/renderer behavior, 720p stats fit and device performance remain to be tested; CI pending. EPG providers/archives/VOD integration still pending.

## Unified TV focus treatment
- Baseline 611c7b0 CI 47689211067 success. User approved the existing Settings row focus as the common design: 2dp inset accent outline (#529BCB), muted focused fill (#344D65), light text; no saturated accent fill for focus and no layout-changing scale. Selected elements retain distinct raised background and appropriate check/active indicator; selected TV button labels have a check, inactive form fields retain a subtle divider outline. Progress indicators and functional accent colors unchanged.
- Shared LunaFocus.kt provides lunaFrame/lunaFocusFrame and lunaButtonColors; applied to common TV buttons and compact actions, settings rows and hence drawers/library, channel rows, VOD posters/hero/episodes/seasons, EPG cells, player OSD/choice panels/timeline, search and source/test text fields. No external glow/shadow animation added, to keep rendering lightweight. Existing focus requesters/key handlers and storage/playback behavior unchanged. CI and actual TV appearance/contrast/remote verification pending; no instrumentation screenshot test available.

## M3U import diagnostics and bounded performance improvements
- Baseline b655192 CI 47690476011 success. User reported very slow M3U8 import on physical TV. Source inspection confirms one AndroidKeyStore encryption per entry and one decryption per entry on index build; actual bottleneck not measured. Retain encryption/AAD and database schema. Parser reads bounded char blocks instead of per-character synchronized BufferedReader reads, preserves byte/char/line bounds and cancellation. Room writes up to 500 records or ~2 MiB ciphertext per batch instead of 100; index scan uses generation + ordinal keyset instead of growing OFFSET. Import total deadline 300s instead of 60s, existing connect/read deadlines and limits unchanged. Check remains 60s. Streaming progress includes wire bytes, parsed channels, elapsed, encryption and storage times; throttled, operation-scoped, no URLs. Safe HTTP status and parser reason shown; HLS manifest distinguished from IPTV catalog. Test for wire progress. No actual provider or device benchmark, CI pending. Further encryption redesign only after profiling.

## Development database reset v4 and diagnostics
- User explicitly requested no compatibility/transition period during development. Room v4 destructively recreates local database only from versions 1–3; re-add sources/re-import playlists and recreate library after update. DataStore unaffected. No dual format or legacy decoder. Old schema files remain historical fixtures. CI prints genuine generated v4 schema once; commit it and restore strict untracked-schema check after validation.
- Plain typed columns for catalog and library; connection endpoint/agent/EPG and format ordinary columns, explicit login/password/device authentication/portal credentials encrypted only if present. M3U Authorization/Cookie headers protected separately; no per-channel crypto for ordinary entries. URLs including embedded query/path secrets are local plaintext by design, never log them. Generation checks, atomic publish, bounds and stale reference handling retained. Stream identity computed during import; index reads metadata-only 1000-row SQL projections. Existing in-memory sorting/filtering preserved for this stage; SQL pagination/filtering is separate follow-up.
- Diagnostics setting persisted default off; local Logcat tag LunaDiagnostics. Fixed events and numeric metrics only, throttled import progress, timing, HTTP/error codes, indexing and stream resolution; no raw exception messages/URL/credentials, no remote upload. New tests verify ordinary M3U avoids Keystore, explicit header protection, index no crypto, logger switch. Actual device timings and new CI pending.

## Уточнение политики шифрования — 2026-12-06
- Пользователь уточнил: шифровать только отдельные поля username/password. MAC, portal key, serial/device IDs/signature, URL и HTTP headers должны быть обычными данными. Это правило заменяет более широкое шифрование v4.
- Baseline текущего HEAD 8da164d подтверждён CI 47693486530 success. Реальная Room schema v4 сохранена, исключение из strict schema guard удалено. Далее отдельный non-destructive переход v4 к новой политике; каталог/источники не нужно стирать заново.

## Credentials-only: ровно логин и пароль — 2026-12-06
- [x] ConnectionCipher сериализует в AES-GCM только username/password. MAC, portalKey, serial, deviceId/deviceId2/signature, endpoint/UA/EPG/format/shift — обычные поля ConnectionRow. Если логин и пароль пустые, KeyStore не вызывается даже при заполненных portal/device полях.
- [x] CatalogPayload сохраняет все допустимые stream headers в обычный headersJson, в том числе Authorization/Cookie. CatalogReader больше не зависит от cipher, M3uCatalogImporter не имеет catalog encryption callback. В каталоге нет runtime AES; CRYPTO_MS импорта всегда 0. Прежние authNonce/authCiphertext колонки остаются nullable и всегда пусты после перехода.
- [x] Room v5, явная non-destructive migration 4→5: старые device/portal поля расшифровываются один раз и переносятся в SQL; source payload перезаписывается только с login/password; старые header payload переносятся в headersJson bounded batch по 32. Источники/revision, published catalog и библиотека сохраняются. При ошибке расшифровки migration откатывается, данные не удаляются. Уже существующий dev fallback для версий 1–3 не изменён.
- Unit tests: состав encrypted JSON строго из двух ключей, roundtrip остальных полей без KeyStore, обычное M3U без crypto, полный HTTP→import→read путь с Authorization/Cookie, безопасные ошибки malformed headers. Robolectric: migration от реальной schema v4 с 65 protected header rows через batch boundaries, сохранение login/password/device fields/catalog/favorites/history; no-crypto migration для обычного M3U и rollback при недоступном legacy key.
- Baseline 8da164d CI 47693486530 success; schema v4 зафиксирована. CI v5/schema проверяется после push. APK не собирается; реальные AndroidKeyStore/обновление установленного v4 и скорость на TV требуют проверки.
- Это последнее правило шифрования, заменяет исторические descriptions полного encrypted catalog, library payload и защиты device/portal/HTTP header fields. URL с query/path credential остаётся обычным URL, автоматического извлечения/шифрования его частей нет. DiagnosticLogger не пишет сырые значения.

- Подтверждение: повторный CI 47694984415 на 7322eb2 — :core:test и :app:testDebugUnitTest BUILD SUCCESSFUL, остановка только strict guard из-за ещё не сохранённой новой schema v5. Schema v5 (identity 9ecad1ce4013bb72b0a7b337fa893787) зафиксирована; окончательный HEAD проверяется отдельным CI. Временная ошибка загрузки KSP не потребовала изменения версий.

- [x] Исправление архитектуры EPG: глобальные URL, общая публикация XMLTV по всем channel IDs, независимая от playlist/generation, загрузка без плейлистов. Старые URL per-playlist переносятся в общий список; legacy M3U header/override остаётся fallback только при пустом общем списке. Настройки refresh/clear глобальные.

- [x] Global XMLTV channel display-name index, exact ID → conservative normalized name (unique match only), manual override/reset from channel context menu, persisted independently of EPG cache; search by name/ID.


## Local import server
- [x] Opt-in Settings → Import from phone/PC on TCP 9118, private IPv4 Wi-Fi/Ethernet, same-subnet peer checks, no codes/auth, static browser form for M3U and global XMLTV URLs. Existing save/import and global EPG DataStore; lifecycle stop, fixed limits, no remote read/delete/settings. Unit tests for HTTP route, Host/Origin, validation, close and subnet. No authentication guarantee; trusted LAN only.
- [ ] Physical TV + phone browser test, optional local M3U/XMLTV file ingestion, other provider forms if requested.


## Performance build
- [x] Local `performance` build type: release inheritance, non-debuggable/profileable, R8 optimized and resource shrinking, debug signing, same applicationId/versionCode, versionName suffix. No debug fixtures, no debugger needed. Existing debug/release unchanged. CI adds :app:minifyPerformanceWithR8 without packaging APK; keep schema guard. Test installation and actual TV performance separately; compare equivalent cache/network/settings. Debug-signed only for local testing, not distribution.

- [x] EPG: separate published-window reads from import mutex; publication revision updates open guide, old compatible schedule stays visible during refresh, global refresh not canceled by unrelated playlist changes. Regression tests; physical TV measurements pending.

- [x] Always-on safe EPG lifecycle Logcat tag LunaEPG with 2-second bounded progress and numeric failure categories; actual published counts and live import status in EPG settings; reject initial empty global refresh. Independent multi-source imports not implemented yet; prioritize diagnosing real provider import first.

- [x] Large XMLTV performance pass: strict fast date conversion, buffered temporary-file download separate from parsing, larger bounded batches, reusable SHA-256, separate timings and timeouts, higher bounded global limits. Validate real-device throughput before independent feed publication.

## M3U Catch-up — этап 1: ядро
- [x] Чистый Kotlin resolver M3uCatchupResolver для уже сохраняемых M3uCatchup metadata. Режимы default (полный HTTP(S) URL), append (query suffix), shift (явный шаблон или SIP-параметры utc/lutc). При отсутствии mode, но явном шаблоне, выбирается default/append по форме шаблона.
- [x] Доступность: только завершённая передача целиком внутри явно заданного catchup-days (1..365); 0 отключает архив, неизвестный срок не угадывается. Ready означает локально сформированный URL, а не проверенную запись на сервере.
- [x] Подстановки utc/start, utcend/end, lutc/now/timestamp, duration, duration:X, offset:X, UTC Y/m/d/H/M/S; синтаксис с фигурными скобками, включая долларовые варианты. Коррекция: из отображаемого времени вычитаются EPG shift и catchup-correction (часы); длительность передачи неизменна. Без сетевых вызовов, Room schema и UI изменений.
- [x] Неверные шаблоны, неизвестные токены, URL не HTTP(S), downgrade HTTPS→HTTP, userinfo, fragment и pipe headers отклоняются. Ready.sameOrigin необходим следующему этапу для политики заголовков; URL не выводится в toString. Cross-origin credentials не должны переноситься автоматически.
- [x] Unit tests для URL, границ глубины, будущих/текущих передач, коррекции, небезопасных шаблонов, наследования M3U.
- [ ] Следом: CatalogReader archive resolution с проверкой поколения/канала, EPG capability, безопасными headers и свежим resolve; интеграция PlaybackKind.ARCHIVE, затем UI и programme-relative seek. Режимы xc/fs/vod, относительные полные шаблоны, форматные расширения и legacy timeshift без явного mode/template пока не поддерживаются. CI и фактические провайдеры не подтверждены.
- Справка по формату: https://github.com/kodi-pvr/pvr.iptvsimple (документированные placeholders и correction; реализация собственная, без переноса GPL-кода).

## M3U Catch-up — этап 2: запуск архива
- [x] CatalogReader.resolveArchive проверяет канал, опубликованное поколение, актуальную глубину архива, EPG shift и шаблон на каждой попытке. Заголовки исходного потока используются только при совпадении origin; на другой origin не передаются. Не подменяет архив прямым эфиром при ошибке.
- [x] LiveZap.archiveLaunch/PlaybackOwner.selectArchive запускают существующую PlaybackSession с PlaybackKind.ARCHIVE, без второго Media3 и без записи архивной позиции в историю Live. OK на отмеченной передаче в отдельном телегиде и подробном EPG запускает архив. В неподдерживаемой передаче показывается сообщение о недоступности.
- [x] Возврат в эфир выбранного канала через Back из чистого архивного видео, действие OSD, выбор канала или кнопку на экране завершения/ошибки. Повторный запуск Live для того же канала действительно переподключает поток. Архив не переводится в preview; текущий Now/Next не отображается поверх архивного видео.
- [x] Добавлены тесты same/cross-origin headers, неверного канала, устаревшего поколения и перехода live → archive → live на одном PlaybackOwner.
- [ ] Проверка реальных провайдеров, точная programme-relative шкала EPG/серверный seek, переход между передачами, отдельная история и resume, дополнительные форматы xc/fs/vod. Пока используется реальная seekable/duration capability Media3, не фиктивная EPG длительность.
- Предыдущий CI 48137984015 остановился до компиляции: Gradle не смог разрешить KSP 2.0.21-1.0.28. Версии не менялись. Новый CI и аппаратная проверка не подтверждены.

## M3U Catch-up — этап 3: шкала EPG и нативная перемотка
- [x] PlaybackLaunch сохраняет выбранную GuideProgramme; архивный OSD показывает название, локальные дату/время начала и конца, текущую позицию в пределах передачи и оставшееся время. Нет пересчёта/растягивания длительности Media3 под EPG.
- [x] ArchiveSeekPolicy ограничивает перемотку меньшей из длительностей передачи и фактического потока. Стрелки выбирают позицию (ускорение при удержании), OK подтверждает, Back отменяет; Live TV и VOD сохраняют прежнюю семантику.
- [x] Media3 сообщает dynamicWindow; подвижное окно и неизвестная длительность не выдаются за фиксированную позицию передачи. При отсутствии seekable показывается ограничение; если поток короче EPG, сообщается фактический доступный предел. PlaybackSession повторно проверяет границы при commit и хранит только достоверный offset для native reconnect.
- [x] Добавлены 3 unit tests ядра и session regression test. Локализация RU/DE/EN.
- [ ] Серверная перемотка посредством повторного разрешения URL со смещённым началом, подтверждение временного соответствия у реальных провайдеров, переход между передачами, история и resume, дополнительные форматы. Пока предполагается, что позиция 0 фиксированного архивного потока соответствует началу запрошенной передачи; серверное смещение без подтверждения не угадывается. Компиляция и тесты на приставке ещё не подтверждены.

## M3U Catch-up — этап 4: серверная перемотка
- [x] Resolver принимает смещение от исходного начала передачи, сохраняет исходные EPG границы и уменьшает duration на смещение. Глубина архива проверяется по всей исходной передаче. Поддержка точных абсолютных секундных токенов utc/start; грубые offset/date-only templates не объявляются server-seek capable. Смещение округляется вниз до секунды и оставляет минимум секунду записи.
- [x] CatalogReader.resolveArchiveSegment заново валидирует опубликованное поколение, принадлежность передачи и метаданные; политика заголовков сохранена. Возможность server seek передаётся без URL в UI.
- [x] PlaybackSession хранит offset сегмента отдельно от локальной позиции Media3. Native seek предпочтителен внутри доступного неподвижного сегмента; иначе повторный resolve и reconnect в той же сессии. Retry использует тот же offset, новый запуск/stop сбрасывают его. Серверный seek подтверждается OK, не выполняется при каждом перемещении фокуса.
- [x] Шкала показывает EPG диапазон, segment offset + позицию Media3 для фиксированного потока; для неизвестного/подвижного окна показывает запрошенное начало и не рисует фиктивный текущий прогресс. Добавлены тесты точных шаблонов, границ глубины и native/server переходов.
- [ ] Подтвердить семантику реального провайдера и точность фактического старта, переход между передачами, историю/продолжение, дополнительные форматы. Компиляция и тесты на приставке пока не подтверждены.

## CI reliability (2026-12-08)
- The complete server-seek revision e8f7b69 passed CI (48141142166). Earlier intermediate pushes compiled against missing Kotlin/resources; future related changes must be pushed atomically. No workflow checks disabled.
- CI 48137984015 failed resolving the KSP plugin; later builds with unchanged versions passed. No version upgrade justified by that transient error.
- CI 48140899161 / 48140687644 failed during Robolectric SDK artifact download, not application assertions. On CI, stage the API 30 and API 35 instrumented jars for Robolectric 4.14.1 through Gradle's normal cache, using separate configurations to avoid version conflict; point Robolectric at the staged directory. Local developer behavior unchanged. Recheck coordinates when Robolectric/test SDKs change. Reference: https://robolectric.org/blog/2023/11/11/improving-android-all-downloading/.
- CI 48141068081 failed the LAN listener test's post-close connection attempt. Verify the actual socket is closed and a fresh server can start, without racing a reused ephemeral port. No test disabled or retry added to conceal failures. New CI still needs verification.

## M3U Catch-up — этап 5: соседние передачи
- [x] Ближайшие предыдущая/следующая передачи того же канала выбираются из опубликованного EPG вокруг исходных границ (два ограниченных окна до 6 часов), без обновления сети. Сначала выбирается ближайшая запись, затем проверяются её метаданные/глубина архива; недоступные и будущие передачи не пропускаются ради более далёких.
- [x] Кнопки «Предыдущая»/«Следующая» с названием соседней передачи находятся в начале архивного OSD и доступны также после завершения/ошибки. При нажатии доступность проверяется заново, устаревшие callback не меняют другой сеанс. Открывается новая передача с начала в том же PlaybackOwner; Live TV и VOD не изменены.
- [x] «Вернуться в прямой эфир» остаётся отдельным явным действием. Автопереход на следующую передачу/канал не включён, для текущей/будущей передачи кнопка архива не появляется. Добавлены unit tests выбора соседей и запрета пропуска. RU/DE/EN.
- [ ] Проверка нового CI, телевизора и реальных провайдеров, затем история/продолжение просмотра и дополнительные архивные форматы.

## M3U Catch-up — этап 6: история и восстановление позиции
- [x] История архива хранится отдельно от LIVE в существующей таблице library_entries (discriminator ARCHIVE), без изменения схемы. Стабильный идентификатор состоит из source/channel/programme и оригинальных UTC границ; не сохраняются URL, HTTP headers, ordinal или поколение плейлиста. Общий предел истории 200 записей и каскад при удалении источника сохранены. Избранное не изменено.
- [x] Архив записывается только после PLAYING, далее checkpoints раз в 15 секунд и при выходе. Позиция = начало сегмента + подтверждённая локальная позиция, ограниченная EPG; неизвестное/подвижное окно не перезаписывает достоверный checkpoint. Ранний конец укороченного потока не считается завершением всей передачи.
- [x] В истории добавлен фильтр «Архив»; записи также видны в «Все» и TV, сортируются вместе с прочей историей. Название, канал, исходная дата и прогресс; удаление и общая очистка. При запуске заново разрешается текущий стабильный канал и проверяется архив. Позиция >=10 с для незавершённых передач восстанавливается серверным запросом при точном шаблоне, иначе нативным seek только после появления реального seekable timeline. При недоступной native seek начинает с начала. Завершённые записи открываются с начала. Пока повторный выбор передачи из EPG начинается с начала; resume предусмотрен из истории.
- [x] Добавлены тесты идентичности, прогресса, неизвестного окна, записи и удаления истории. Новая сборка и реальные провайдеры требуют проверки. CI исправлений 108cdd8 прошёл успешно.

## M3U Catch-up — этап 7: Flussonic
- [x] catchup=fs / flussonic (включая catchup-type, уже поддерживаемый парсером). Автогенерация ограниченных DVR URL из документированных live endpoint: index.m3u8, index.fmp4.m3u8, index.mpd, mono/video/videoN.m3u8, mpegts (и mpegts.ts). Canonical archive для index/DASH/TS; сохраняются протокол, origin, порт, encoded path и query (включая токены). Неизвестные suffix отклоняются, unbounded timeshift не используется. Явный catchup-source приоритетен: абсолютный шаблон или query suffix проходят общую валидацию.
- [x] Применяются прежние ограничения глубины/завершённости, EPG shift/correction, защита URL и точный секундный server seek с исходным концом передачи. Поддержка автоматически используется в отметках архива, плеере и истории через общий resolver. UI и схема Room не изменены.
- [x] Регрессионные тесты aliases, HLS/fMP4/DASH/TS, query, коррекции, seek, ограничений и неизвестных URL. Источники: https://flussonic.com/doc/fms/protocols/hls/ ; https://flussonic.com/doc/api/streaming/ ; https://flussonic.com/doc/fms/dvr/api/ .
- [ ] Проверка реальных серверов/провайдеров и CI; TS archive endpoint является экспортом конечного фрагмента, возможность воспроизведения зависит от сервера. Не гарантируется доступность записи или поддержка всех legacy/custom URL. Далее Xtream Codes Catch-up.

## M3U Catch-up — этап 8: Xtream Codes (M3U)
- [x] catchup=xc: explicit catchup-source приоритетен. Без шаблона распознаются /live/user/password/id и /user/password/id с numeric stream ID и расширением ts/m3u8 или без расширения; формируется /timeshift/user/password/minutes/YYYY-MM-DD:HH-MM/id с сохранением origin, encoded credentials, query. Незнакомые структуры не угадываются. Источник формата: https://github.com/kodi-pvr/pvr.iptvsimple и https://github.com/worldofiptvcom/xtream-codes-api-documentation/blob/master/ENDPOINT_REFERENCE.md (не официальная спецификация панели).
- [x] Автоматический маршрут требует минутного выравнивания скорректированного начала и длительности; формат даты UTC после прежней catchup-correction/EPG shift, часовой пояс панели не определяется из M3U. Для точных явных шаблонов сохранена прежняя секундная точность. Server seek и resume используют шаг 60 секунд для auto XC и 1 секунду для точных форматов; нативная перемотка доступна с прежним шагом. Добавлены тесты.
- [ ] Проверить реальные серверы, часовой пояс и совместимость, отдельный Xtream API login/provider (tv_archive, tv_archive_duration), legacy/custom routes и VOD catch-up. CI истории 71f7a82 прошёл успешно; новые проверки ещё не подтверждены.

## M3U Catch-up — этап 9: Legacy SIPTV и VOD с временным шаблоном
- [x] Legacy `timeshift=N` нормализуется в shift только при отсутствии явно заданного catchup/catchup-type и catchup-source, если именно timeshift определяет глубину. Channel overrides global, 0 отключает архив, catchup-days/tvg-rec сами по себе не определяют протокол. Для уже импортированных плейлистов необходим повторный импорт/обновление (сохранённые строки без типа неоднозначны); миграция Room не требуется.
- [x] `catchup=vod` с явным полным HTTP(S) временным шаблоном и объявленной глубиной использует общую проверку завершённости/безопасности URL. Это отдельная запись: server seek через подмену начала отключён; только native seek после проверки timeline. По-прежнему не поддерживаются plugin:// и идентификатор XMLTV catchup-id, поскольку его надо отдельно протянуть через парсер, cache и history; не угадываем ID. Текущие/будущие записи не предлагаются.
- [x] Тесты парсинга, приоритетов и интеграции legacy, VOD, запрещённых протоколов/неизвестной глубины; собственная реализация по документации https://github.com/kodi-pvr/pvr.iptvsimple#supported-m3u-and-xmltv-elements .
- [ ] CI 48146337554 остановился до компиляции при разрешении marker KSP 2.0.21-1.0.28; перезапущен без изменения версий. Новая сборка и реальные провайдеры требуют проверки. Далее XMLTV catchup-id для HTTP(S) VOD и аудит архивной подсистемы.

## M3U Catch-up — этап 10: XMLTV catchup-id
- [x] SAX читает необязательный programme catchup-id с ограничением длины/символов, включая pending без stop; сохраняется в nullable EpgProgrammeRow.catchupId. Миграция EPG 6→7 добавляет только колонку, старые снимки остаются читаемыми. ID появляются после обычного обновления EPG. Batch insert 100×9 = 900 bind-параметров, учёт длины ID в ограничении batchChars. Основная БД и идентичность передач не изменены.
- [x] Общий resolver принимает XMLTV ID: безопасный opaque token в path/query шаблоне, полный HTTP(S) URL только в VOD с целым catchup-id placeholder (включая отсутствие explicit source). ID не может подменить authority, внедрять параметры или переходить HTTPS→HTTP. Серверный seek для ID-записей отключён; правила глубины/завершённости сохраняются. plugin://, будущие записи и VOD без известной глубины намеренно не поддерживаются. Источник: https://github.com/kodi-pvr/pvr.iptvsimple#catchup-format-specifiers .
- [x] CatalogReader передаёт ID для отметок/запуска; история не сохраняет ID/URL, при повторном открытии ищет точное совпадение ID передачи и границ в текущем опубликованном кеше, иначе использует прежний временной resolver (ID-required запрос не разрешится). Без дополнительных сетевых запросов. Реальные провайдеры и CI требуют проверки.

## M3U Catch-up — аудит 1: безопасность HTTP и конец передачи
- Архивный Media3 использует OkHttpDataSource с проверкой origin каждого сетевого запроса (включая redirect и HLS/DASH children), без DefaultDataSource fallback к file/content. На другом origin удаляются пользовательские request headers, Authorization/Cookie/Referer/Origin; User-Agent заменяется на LunaTV. HTTPS→HTTP запрещён даже для дочернего URL. Live/VOD transport не изменён. Используется media3-datasource-okhttp той же версии 1.5.1; дополнительный модуль требует CI.
- Если фиксированный архивный timeline фактически длиннее EPG, PlaybackSession завершает передачу при достижении original duration - segment offset, с сохранением конечной позиции; подвижное окно/неизвестную длительность не интерпретирует как EPG clock. При ENDED с неизвестной позицией сохраняется последний известный checkpoint. Тесты redirect, cross-origin children, same-origin headers, HTTPS guard, EPG end и history.
- CI Legacy/VOD прошёл успешно; XMLTV catchup-id ещё проверяется. Провайдерские/TV тесты, замеры производительности и остальные части аудита остаются незавершёнными. Новая сеть намеренно не расширена на Live/VOD в этом коммите.

## TV — источник пиконов
- [x] Настройки → Внешний вид → ТВ → Источник пиконов: M3U с резервом EPG (старый default), EPG с резервом M3U, только M3U, только EPG. DataStore сохраняет выбор; общий LiveLogo используется в телегидах, меню, OSD и каталоге. Приоритеты проверяются лениво; успешная первая картинка не вызывает резервный запрос. При EPG используются опубликованные XMLTV channel icon src и существующая привязка, включая ручную; нет обновления EPG при загрузке пикона. При выключенных логотипах настройки источника скрыты. Тот же ограниченный кеш 16 MiB, 3 параллельных загрузки, размер 128; нет массовой загрузки, дискового кеша или переноса credentials. RU/DE/EN. Нет миграции.
- CI XMLTV catchup-id (48147859894) и первого аудита HTTP/границ (48148404919) завершены успешно. CI пиконов требует проверки; далее аудит retry и ошибок Catch-up.

## M3U Catch-up — аудит 2: повторное подключение
- Retry заново разрешает тот же серверный segment offset, но архивный native resume теперь применяется только после получения PLAYING и проверки реальной неподвижной seekable timeline; Media3 не получает непроверенную начальную позицию. BUFFERING и неподтверждённый seek не заменяют последний наблюдавшийся checkpoint. Новый серверный seek очищает pending native resume. VOD/Live оставлены без изменений. Regression test: retry после buffering, сохранение offset, восстановление после проверки, отсутствие retry при AUTHENTICATION.
- Следом: проверка производительности/памяти отметок архива, фокус/навигация и аппаратные замеры. Реальное воспроизведение ещё не подтверждено.

## M3U Catch-up — аудит 3: производительность архивных отметок
- Локальная проверка static archive URL мемоизируется в ограниченном LRU (4096 boolean-результатов). Ключ включает digest поколения/строки/URL/настроек/shift, границы EPG и digest catchup-id; не хранит URL, ID или Programme objects. Для динамических шаблонов now/lutc/timestamp/offset (в том числе implicit shift) остаётся полный resolve. Проверка публикации, завершения и глубины выполняется каждый раз, даже при попадании в кеш. Нет сетевых запросов, изменений схемы и UI.
- Тесты статичности, ограничения LRU, смены metadata и ID, времени/глубины и обратной коррекции часов. Реальные CPU/heap замеры пока не выполнены, сокращение числа вычислений не равно измеренному ускорению.

## TV — производительность пиконов и память
- Одновременные загрузки одного cacheKey сериализуются через 64 фиксированных coroutine mutex stripes, с повторной проверкой bitmap cache и negative cache под lock. Отсутствующие/ошибочные изображения запоминаются на 30 секунд (LRU 512 digest keys); fallback к другому URL сохраняется. Cancellation не кэшируется как ошибка, не создаются фоновые загрузки. Успешные bitmap: прежние 16 MiB, TTL 15 минут; максимум 3 сетевых загрузки. Нет дискового кеша, массовой загрузки, хранения raw URL или новых зависимостей.
- Добавлены Robolectric/MockWebServer tests конкурентных запросов, TTL, scope isolation и fallback. Измерения CPU, heap и плавности на приставке не проводились; физическую экономию памяти не заявляем. Далее аудит фокуса и навигации.

## M3U Catch-up — аудит 4: навигация и фокус
- Полный и боковой телегид при открытии из архива используют начало просматриваемой передачи на соответствующем канале; остальные строки остаются на обычной временной шкале. Диапазон ±7 дней сохраняется, старые записи за пределами диапазона открывают ближайшую допустимую границу. Боковой календарь учитывает DST. Embedded live guide сохраняет live-only поведение.
- Завершение/ошибка потока за открытым модальным телегидом не закрывает его, кнопка GUIDE работает также на terminal screen. Полный телегид защищён от повторного закрытия/запуска одним нажатием. Модальное окно не передаёт перемотку/зап команды нижнему плееру. Потерянный key-up не блокирует свежий key-down, повторное удержание общей команды не вызывает многократное действие; seek repeat остаётся. OSD selection сбрасывается при смене архивной передачи/канала, соседние кнопки не исчезают при асинхронной проверке (busy guard остаётся). Два теста календарного/горизонтального восстановления. Физические DPAD/focus tests на TV ещё нужны; не заявляем, что проверена визуальная навигация.

## M3U Catch-up — аудит 5: интеграционная проверка
- CI 48150895705 (archive marks), 48151030590 (artwork), 48149863820 (retry) зелёные; 48151907290 (navigation) не дошёл до компиляции: KSP marker resolution. В settings.gradle.kts используем прямой implementation artifact symbol-processing-gradle-plugin с неизменной requested version, только Maven Central для группы KSP. Это не гарантирует устранение сетевых сбоев. CI не ослаблен.
- PlaybackOwner перед сменой/stop считывает последний SessionState для сохранения archive history, даже если асинхронный collector ещё не получил sample. Интеграционный тест owner: LIVE→ARCHIVE→server seek→соседняя передача→LIVE, разные history keys, сохранение checkpoint, отклонение wrong channel/stale generation, один engine. Не меняет схему или Live/VOD tracker.
- В docs/CATCHUP_ACCEPTANCE.md добавлен сценарий функциональных проверок на приставке, миграции, замеров RAM/CPU и безопасной фиксации результатов. Реальные тесты и новый CI пока не выполнены. Не считаем аппаратную приёмку завершённой.

## Catch-up — локальная диагностика недоступной записи
- При OK на завершённой передаче без отметки в полном/боковом телегиде выполняется одно локальное чтение параметров текущего канала и тот же M3uCatchupResolver. Вместо общего отказа показывается безопасная категория: нет/отключены параметры, неизвестная глубина, вне глубины, не завершена, неподдерживаемый тип, несовместимый шаблон/ID, время, URL, устаревший каталог, ошибка чтения или параметры подходят (серверная доступность не проверялась). Только enum → локализованный текст, без URL, ключей, названий провайдера, шаблонов или exception message. RU/DE/EN. Нет сетевых запросов и изменений правил безопасности. Тест категорий. Точный формат пользовательского плейлиста пока неизвестен; исправление совместимости требует диагностического результата, а не секретной ссылки.

## Catch-up — совместимость A05
- Пользовательский A05 означает локально неподдерживаемый тип (либо ранее отсутствие типа с указанной глубиной), не проверку наличия записи на сервере. Точный тип пользовательского плейлиста не известен, секретный URL не нужен. По https://faq.ott-nav.com/formats/catchup добавлены distinct modes archive (archive/ archive_end), timeshift (timeshift/timenow), fallback shift для отсутствующего типа при положительной объявленной глубине. Для этих новых режимов поддерживаются literal HTTP(S) alternate base, явный временной шаблон/суффикс; исходная политика origin, HTTPS и retention сохраняется. Неизвестные явные типы не угадываются. Existing legacy timeshift tag→shift unchanged. Решение в resolver работает и для ранее импортированных записей, если метаданные сохранены. Кеш static archive, dynamic timeshift не кешируется. Тесты URL, query, seek, retention, unsupported. CI диагностики b565d54 — success; новый CI и поток пользователя ещё не проверены.

## TV — читаемость горизонтальной сетки телегида
- По результатам проверки на приставке увеличены строки embedded TV guide 34→44 dp и полноэкранного GuideScreen 40→48 dp; ширина колонки 168→192 / 140→168 dp, пиконы 30×24→36×30 dp. Названия каналов 12→14 sp, передачи 11→13 sp, шкала 11→13 sp, номера 10→12 sp. Названия каналов белые, синий только при фактическом фокусе программы в строке и активном окне; названия передач (включая заголовок выбранной передачи) белые. Синяя рамка, архивные отметки, линия времени, прозрачность, preview layout и логика навигации сохранены. LiveProgrammeColumns/боковое меню не изменены. Размеры выбраны по скриншотам; подтверждение на физическом TV и CI ещё требуется.

## TV — выезжающий телегид: дата и читаемость
- Только LiveProgrammeColumns: отдельная колонка даты 58→66 dp, контрастный полупрозрачный фон и вертикальный разделитель 1 dp, центрирование двух строк (день недели 12 sp полужирный, дата 13 sp), архивная отметка остаётся слева от разделителя. Общий LiveOverlayRow получает opt-in guideRow (default false): min height 34→44 dp, время 10→12 sp, передача 12→14 sp. Заголовок канала 16→18 sp, дата заголовка 11→13 sp, пиком 44×40→48×44 dp; справа заголовок 19→21 sp, канал 14→16 sp, описание 12→14 sp. Прозрачность панелей, цвета текста, фокус, размеры панелей и навигация сохранены. Обычное боковое меню и горизонтальные телегиды не изменены. CI предыдущего GuideScreen 48162055770 успешен; новая сборка и TV-проверка ещё нужны.

## TV — полноэкранный телегид без прыгающего заголовка
- Только videoOverlay && !embedded: удалена верхняя динамическая карточка, шкала времени остаётся вверху. Под выбранной строкой добавлена неинтерактивная полноширинная карточка fixed height 2×48+4=100 dp с названием, временем, прогрессом, описанием до двух строк и архивной диагностикой/статусом. Карточка принадлежит тому же lazy item, не меняет индексы каналов или ключи фокуса. При выборе новой строки минимально прокручиваем список, если после измерения карточка не помещается; изменение текста само по себе не запускает прокрутку. Состояния loading/empty имеют тот же размер. Сетка TV с preview, боковой телегид, цвета и прозрачность существующих строк не изменены. Проверка реального DPAD/геометрии на TV ещё нужна.

## Xtream Codes API — этап 1: проверка доступа и категории
- [x] XtreamApi (core): независимая реализация GET player_api.php, URL encoding username/password, server prefix, login user_info.auth/status/allowed_output_formats, get_live_categories/get_vod_categories/get_series_categories. Используем Gson 2.11.0 streaming reader strict и coroutines 1.9.0 (совпадает с app); JSON ≤2 MiB после декомпрессии, категории ≤10 000, invalid/incomplete не становятся пустым успешным каталогом. Ограничены таймауты, отмена отменяет OkHttp Call, redirects запрещены для API credentials, исключения только ProviderFailure без raw URL/body. Не используем server_info.url для переноса credentials. HTTP поддерживается для совместимости; HTTPS предпочтителен. Этап не является полноценным Provider, каталога и воспроизведения пока нет.
- [x] Проверка сохранённого Xtream источника в Sources UI через имеющийся контроллер, access verified без M3U counts и без импорта. RU/DE/EN. Тесты MockWebServer auth, URL encoding, category actions, response errors, redirects, body limit, controller. Без миграции БД. Ссылки на форматы: https://github.com/ArjunZe/xtream-codes-api-v2-doc и https://github.com/worldofiptvcom/xtream-codes-api-documentation/blob/master/XTREAM_CODES_API_DOCUMENTATION.md (community documentation). Следом bounded live stream import, tv_archive metadata, EPG и playback, затем VOD/series.
- CI выезжающего телегида 48163761803 зелёный. CI полноэкранного 48164502022 остановился на KSP до компиляции; новая проверка ещё не подтверждена.

## Xtream Codes API — этап 2: Live TV
- [x] get_live_streams: независимый streaming JSON parser, cap 32 MiB decoded / 100000 rows, strict complete response, distinct numeric IDs, category/name/num/epg_channel_id/stream_icon, tv_archive+duration retained as metadata. API responses cannot override playback destination (direct_source ignored). Source login uses advertised output formats, AUTO TS preferred or HLS when HLS-only; explicit formats respected. No full response string copy; bounded model list retained until staged import. Category groups use existing name-based groups. Documentation https://github.com/worldofiptvcom/xtream-codes-api/blob/master/docs/player-api/live-streams.md .
- [x] Existing catalog generation transaction shared by M3U and XTREAM; Live enabled required for Xtream import, errors/cancel leave last published generation intact. Batches 250, existing storage caps. Store opaque xtream:streamId:extension, not credential-bearing playback URL; stable stream key uses ID, no login/password. CatalogReader validates generation and decrypts saved credentials only on resolve. Existing manual/global XMLTV mapping and logo path available. Sources UI Check/Import, RU/DE/EN; VOD/series and archive playback not yet connected. Auto xmltv.php and archive marking/resolution next. No schema migration.
- [ ] Verify CI, real provider with TS/HLS, test live on TV. Byte progress not measured for this API (count only). Empty/duplicate/malformed response fails without replacing published snapshot. Unrecognized provider-specific routes and timezone not guessed.

## Xtream Codes API — этап 3: XMLTV и Catch-up
- Automatic xmltv.php with encoded credentials derived from encrypted connection at runtime; existing explicit source EPG and global EPG override it. No credential-bearing auto URL in headerJson or snapshot (fingerprint digest only). Automatic authenticated XMLTV rejects redirects; existing general XMLTV unchanged. No new DB columns. Reuse source-wide EPG cache, IDs, manual bindings, picons.
- Imported tv_archive=1 and valid duration stored in existing catchupType/Days. Pure marker/diagnostic check uses synthetic origin, no credentials. Actual archive playback resolves fresh credentials and constructs same-origin prefix-aware timeshift route using the existing minute-aligned XC policy, original retention and EPG shift. Prior imports need normal catalog refresh to populate fields. No live fallback, no guess of provider timezone; supported archives need aligned programme boundaries. Existing M3U preserved. Tests for URL, retention, marks, resolve, automatic/global XMLTV. CI first Xtream green; stage2 failed obsolete M3U-only availability assertion, updated for Xtream. New CI and real provider not verified. Next VOD catalog architecture.

## Xtream Codes API — этап 4: фильмы VOD
- [x] get_vod_streams/get_vod_info, bounded JSON, numeric stream IDs, validated provider metadata, poster, optional rating/year/runtime/genres/cast. No direct_source trust; resolve via configured prefix /movie/user/password/id.extension; unsupported extension not guessed. API credentials encrypted in connection store, no new schema.
- [x] Existing VOD screen reads only enabled Xtream sources with loadMovies; revision-aware catalog selection and session memory, local whole-catalog search/year/sort before 50-item pagination, one bounded in-memory snapshot per active repository. No disk VOD import in this stage. Movie details from provider, playback and movie history/resume using existing owner. Source revisions checked before/after API requests including resolve. Series remains pending. CI previous stage 48168016380 success; VOD CI/device/provider tests pending.

## Xtream Codes API — этап 5: сериалы и эпизоды
- [x] get_series/get_series_info, strict bounded JSON (32 MiB/100000 series/20000 episodes per series), season map and sequential season arrays, episode sorting, real episode IDs only, explicit season consistency, unsupported container rejected on resolve. Route /series/user/password/episodeId.extension from configured endpoint; no direct_source trust. Community API reference https://github.com/worldofiptvcom/xtream-codes-api-documentation/blob/master/XTREAM_CODES_API_DOCUMENTATION.md .
- [x] Existing series screen wired to enabled Xtream sources with loadSeries, categories, local search/year/sort before pagination, seasons inferred from actual episodes (metadata-only seasons do not create playable episodes), 50 items/page. One movie and one series catalogue snapshot in RAM, one cached series detail, source revision checks. Episode key seriesId:episodeId supports re-resolution and history after restart without URL storage. Return from player restores selected item through session memory; physical DPAD/season focus tests still required. No schema migration. CI/device tests pending. Next: integration audit VOD and metadata enrichment.

## Xtream VOD — интеграционный аудит 1
- Loading sources distinct from a genuinely empty list: do not prune catalog/selection on initial flow emission after playback; clear selection only after a real source list excludes it.
- Single bounded query result per active repository, serialized access. Reuse complete filtered/sorted result when requesting consecutive pages; never reuse across query/category/snapshot change. No extra network requests; cancellation before publication. Source revision checks remain on each page. This is a reduction in repeated work, not a measured TV speedup.
- HistoryTracker ignores unknown/dynamic timeline for checkpoint replacement; persists last known position on terminal event. PlaybackOwner flushes current session sample before stop/switch; database retains prior verified VOD progress when new launch produces only unknown duration. Tests for cache, history and repository. No schema migration. Further provider compatibility, actual DPAD, CPU/RAM and CI verification remain necessary.

## TMDB — этап 1: безопасный клиент метаданных
- [x] Xtream retains typed explicit tmdb/tmdb_id and imdb_id/imdb for movie list/detail and series list/detail; malformed IDs omitted. No change to playback IDs, catalog availability or history.
- [x] TmdbMetadataRepository: exact typed external ID, optional single typed IMDb /find result; no title guessing, no IPTV URLs/credentials/titles in TMDB requests. HTTPS fixed production host, separate Bearer token, redirects disabled, cancellation, bounded 1 MiB JSON, timeout 20s, serialized request lane, LRU128 / positive TTL6h / no-match TTL15min / temporary auth and rate-limit backoff. Localized detail + credits, titles/overview/posters/backdrops/year/runtime/rating/genres/cast. Strict CDN relative image path. Failures return null enrichment, not a catalog error. No episode availability inferred from TMDB. Tests MockWebServer, no real token used.
- [ ] App activation: encrypted user token setting, optional detail enrichment, locale changes, attribution in About (official approved logo and exact notice), real API verification. Do not enable until attribution is complete. No token committed or embedded in APK. Official docs: https://developer.themoviedb.org/docs/authentication-application ; https://developer.themoviedb.org/docs/finding-data ; https://developer.themoviedb.org/docs/append-to-response ; https://developer.themoviedb.org/docs/image-basics ; https://developer.themoviedb.org/docs/faq .

## TMDB — этап 2: настройки и карточка VOD (до активации)
- Settings → TMDB: masked write-only token input, encrypted DataStore payload using Android Keystore AES-GCM with separate AAD, replacement/removal, system/RU/DE/EN language. Plaintext never in saveable state or prefs. Replacing token disables service. Config revision guards result application; client cache scoped to token revision. Detail enrichment separate from provider load so it cannot block playback or catalog; no bulk poster fetch; exact external ID only. No schema migration.
- Release gate TmdbAttribution.ready=false intentionally blocks network calls and enable action until approved official logo is bundled and displayed in About with required attribution notice. Official FAQ accessible, logos page blocked by robots, no unverified brand art added. Token can be prepared locally without using API. CI of VOD audit and TMDB core green; new tests/device checks pending.

## TMDB — этап 3: атрибуция и активация
- Добавлен предоставленный пользователем SVG blue_square_1 (SHA-256 совпадает с именем файла: 5bdc75aaebeb75dc7ae79426ddd9be3b2be1e342510f8202baf6bffa71d7f5c4); оригинал в docs/assets, Android VectorDrawable сохраняет viewport, path и три цвета градиента. Официальная страница и прямой URL при проверке недоступны; независимая сверка происхождения не выполнена, используем предоставленный пользователем ресурс.
- About: логотип TMDB менее заметен, чем LunaTV; точное обязательное уведомление на английском, адрес themoviedb.org. В настройках также отображается уведомление. Требования: https://developer.themoviedb.org/docs/faq .
- TmdbAttribution.ready=true; пользователь сам сохраняет свой API Read Access Token и включает сервис. По умолчанию выключено; смена токена выключает сервис. Не выполняем запросов без активного opt-in. Обновлён тест настроек; предыдущий CI 48174531341 success. Новая сборка, внешний API и визуальная проверка TV ещё не подтверждены.

## TV — выбор плейлиста в выезжающих группах
- Добавлен переключатель под заголовком групп/категорий: конкретный активный опубликованный плейлист или «Все плейлисты». Выбор раскрывается внутри существующей панели, после выбора остаются категории. Пункт «Все каналы» снимает фильтр группы, не меняет выбранный плейлист. По умолчанию сохраняется прежний выбор первого источника; все плейлисты выбираются явно. При объединении одинаковые имена групп объединяются, каналы не дедуплицируются; исходные sourceId/generation/ordinal/stableId сохранены. Общий предел 100000 каналов, превышение показывает ошибку вместо частичного списка. EPG запрашивается отдельно по исходным источникам; mixed queue supports zap/group switch; source labels follow playing channel. CI previous TMDB failed staging Robolectric dependency before tests. Device UI/EPG cross-source verification pending.


## TMDB — упрощение настроек и диагностика
- Единственное поле API-key, ввод скрыт, не восстанавливается из расшифрованного хранилища. Полный v3 API Key (32 hex) или JWT Read Access Token сохраняется зашифрованным после паузы 700 мс, автоматически активирует сервис и запускает GET /3/configuration. Незавершённый ввод не заменяет сохранённый ключ. При повторном входе в настройки ранее сохранённый ключ проверяется и активируется. Язык метаданных системный, статус подключения и результата загрузки в карточках VOD — RU/DE/EN. Нет URL, токена или тела ответа в диагностике; запросы только на TMDB, редиректы запрещены. Документация: https://developer.themoviedb.org/docs/authentication-application .
- В Xtream details сохраняем явный идентификатор из списка при отсутствии в подробном ответе, только для совпадающего VodKey; поддерживаем ID в movie_data. Тесты MockWebServer проверки подключения, отказа, backoff, API-key, сохранения ID; test auto-enable storage. CI и реальные API/TV ещё не проверены. Поиск по названию/году, видимые постеры и постоянный кеш остаются отдельными этапами. Старый ключ можно заменить вводом нового; отдельная кнопка удаления по запросу убрана.


## TMDB — строгий резервный поиск по названию и году
- Пользователь подтвердил получение метаданных на карточке «Оппенгеймер» после упрощения настроек. При отсутствии внешних ID выполняется /3/search/movie (primary_release_year) или /3/search/tv (first_air_date_year), затем запрос details. Только точное нормализованное совпадение локального/оригинального названия и года, единственный ID на полной первой странице, повторная проверка details. Без года, при конфликте года, неоднозначности или нескольких страницах — fallback к IPTV. Явные ID сохраняют приоритет; неверный ID не заменяется предположением. Убираются только известные метки качества/языка и ограниченный суффикс года; bare year удаляется только если независимый год совпадает. Дополнительно сохраняем год из списка при отсутствии в details.
- Передаём в TMDB очищенное название и год только при резервном поиске открытой карточки; IPTV URL, учётные данные, идентификаторы источника не отправляются. Ограничены длина, контрольные символы, URL/credential-like фрагменты. Используется существующий ограниченный RAM cache/negative cache/backoff. Тесты MockWebServer: movie search, локализация, неоднозначный TV, несколько страниц, отсутствие года, подозрительная строка, конфликт года, повторное использование кеша. CI и реальные поиски пока не проверены. Постеры видимых карточек и постоянный кеш остаются отдельными этапами.
- API: https://developer.themoviedb.org/reference/search-movie и https://developer.themoviedb.org/reference/search-tv .


## TMDB — политика кеша (уточнение пользователя)
- Только ограниченный кеш метаданных в RAM (до 128 записей), TTL 10 минут от получения результата, включая отсутствие совпадения. Просроченные записи удаляются при следующем обращении; попадание в кеш не продлевает TTL. После перезапуска процесса кеш отсутствует. Не добавлять постоянный дисковый кеш метаданных TMDB. Существующий кеш EPG и общая политика загрузки изображений не меняются этим этапом.
- Регрессионный тест проверяет успешный и отрицательный результат до 599999 мс и повторный запрос ровно через 600000 мс. CI пока не подтверждён. Следом — ограниченная загрузка метаданных/постеров видимых карточек.


## TMDB — постеры и задники каталога
- Для реальных Xtream Movies/Series сетка обогащает только layout-visible позиции (не более 32, сначала текущий выделенный элемент на новом viewport). Запросы последовательны, пауза 180 мс при изменении viewport и 125 мс между запросами, collectLatest отменяет старую очередь при прокрутке/смене экрана. При открытии меню/контекстного меню или карточки запросы сетки прекращаются. Временное UI-состояние хранит только URL текущих видимых карточек, удаляется при уходе из viewport; каталог, сортировка, названия и playback key не изменяются.
- Постеры TMDB имеют приоритет, прежний постер провайдера остаётся fallback. Задник выделенного фильма/сериала отображается под сеткой с затемнением, только после 300 мс стабильного выделения; старый запрос отменяется, задники соседей не скачиваются. В подробной карточке используется тот же backdrop (декодирование до 1024 px, постеры до 512 px), без изменения логики воспроизведения. Если TMDB недоступен, используются изображения провайдера.
- URL image.tmdb.org получают TTL bitmap cache 10 минут, остальные изображения сохраняют прежние 15 минут; общий лимит 16 MiB, RAM only, максимум 3 параллельных загрузки изображений; API cache 128 записей / 10 мин. Нет постоянного кеша или массового обогащения. Тесты выбора видимых строк, ограничения и проверки устаревших индексов, тест TTL по точному домену. CI и реальные замеры/визуальная проверка TV пока не подтверждены.


## VOD — единый выбор плейлиста и категорий (Movies / Series)
- Пользователь подтвердил экран каталога с постерами и динамическим задником. Верхняя панель VOD: слева название активного плейлиста (кнопка открывает существующий left drawer), справа поиск; прежние сортировка, фильтр года и сброс перенесены в экран поиска. Сетка/задник/карточки не меняют дизайн. Первый доступный плейлист открывается сразу без отдельного source chooser; выбор и категории используют MainMenu/DrawerCategories как TV. Back в корне открывает основной уровень меню.
- Вариант «Все плейлисты»: независимый CombinedVodRepository поверх общего PlayableVodRepository, категории с одинаковым названием объединены, выдача ленивыми страницами по источникам. Идентификаторы VodKey, детали, сезоны, эпизоды, история и resolve остаются привязаны к исходному источнику, включая совпадающие mediaId. Состав и revision источников привязаны к курсору. Поиск и год поддерживаются, если поддерживаются всеми источниками; общий порядок — порядок источников, глобальная сортировка в этом режиме не предлагается, поскольку каталоги не загружаются целиком. В одном источнике сортировки прежние. Ошибка источника не превращается в пустой успешный результат. Прежние source snapshots остаются ограниченными на уровне активного просмотра, при смене режима старый aggregate освобождается. Фокус восстанавливается после закрытия drawer, запрос запуска воспроизведения отменяется при смене источника.
- Grid keys включают sourceId+mediaId; проверка видимой области TMDB также использует составной ключ. TMDB зависит от общего признака supportsTmdb, не от типа Xtream; demo отключён. Общий интерфейс готов для будущих провайдеров, сами Stalker/VPortal/M3U VOD этим этапом не реализованы. Тесты объединения категорий, пагинации, пустых источников, поиска/года, маршрутизации playback, коллизий grid keys. CI постеров и задников 48185393542 success. Новый CI и аппаратная проверка D-pad, возврата фокуса, видимости задника/постеров и нескольких реальных источников ещё требуются.


## VOD — постоянная строка поиска
- По уточнению пользователя заменена кнопка «Поиск» на редактируемое поле в правой части верхней строки Movies/Series: placeholder «Название» (RU/DE/EN через существующий ресурс), иконка лупы внутри справа. Название плейлиста остаётся слева, поле шириной 220 dp, отдельный экран поиска не открывается. Запрос применяется после 350 мс без ввода или сразу по IME Search, сетка остаётся на экране, автоматический фокус сетки подавляется при редактировании. При Back сброс запроса сохраняется. Сортировка/год/сброс перенесены в существующее контекстное меню карточек (долгий OK); без карточек можно очистить текст прямо в поле или Back. TV CatalogSearch не меняется. Фокус/клавиатура и геометрия нуждаются в проверке на TV.
- Предыдущий CI 48188209857 не завершил тесты: Maven Central HTTP 429 при :app:stageRobolectricSdkJars. Новый CI пока не подтверждён.


## VOD — информационная область и семь постеров
- По согласованному макету Movies/Series: прежняя верхняя строка плейлист/поиск; единый backdrop на всю область под строкой, затемнённый горизонтальным градиентом (слева 91%, справа 56%). Никакого отдельного баннера. Поверх фона неподвижная неинтерактивная область (43% доступной высоты, максимум 212 dp) с крупным названием, рейтингом/годом/длительностью/жанрами, актёрами до 6, режиссёром, описанием до 3 строк. Название и строки метаданных ограничены одной строкой. Под ней прокручиваемая сетка 7 колонок независимо от прежнего параметра posterColumns; оценка внизу поверх постера (уважает showRating), подпись строго 1 строка с ellipsis, отдельная строка года удалена. Размеры/затемнение выбраны для проверки на TV.
- TMDB crew job Director, без подстановки producer/creator; Xtream director в detail/series. Сведения из TMDB имеют приоритет, fallback на данные провайдера; при неполном preview после 300 мс запрашиваются детали только выделенной записи с проверкой полного VodKey. Фокус/открытие меню отменяют запрос, отсутствующие поля не выдумываются. Видимые карточки используют существующий ограниченный последовательный загрузчик TMDB; фокус в приоритете, рейтинг на постере из TMDB с fallback, исходные названия постеров и playback key сохранены. Нового постоянного кеша нет, TTL API/изображений TMDB остаётся 10 минут. Добавлены тесты режиссёров, объединения деталей, необходимости запроса и числа колонок. CI предыдущего inline-search 48189240609 success; новый CI и TV-приёмка не подтверждены.


## VOD — целые ряды и цвет подписей
- По скриншоту реального устройства устранён остаток предыдущего ряда: высота карточки равна высоте viewport сетки, без вертикальных padding; clipToBounds, после изменения выделенного ряда позиция выравнивается по его первому индексу после завершения обычной прокрутки Compose. Семь колонок, последний неполный ряд тоже выравнивается. Постер занимает оставшуюся высоту карточки (Crop), заголовок 1 строка, оценка поверх. Добавлен тест вычисления начала ряда.
- Подписи «В ролях:» и «Режиссёр:» используют C.Accent, имена белые; локализованные строки сохранены. Фон, высота информационной области, поиск, TMDB и кеш не изменены. CI предыдущего дизайна 48193334736 success; новый CI и визуальная проверка целых рядов на ТВ пока не подтверждены.


## VOD — переход между рядами и анимированные действия
- Right на седьмой карточке переносит фокус на первую карточку следующего ряда (при наличии загруженного результата или после штатной дозагрузки страницы); в конце каталога остаётся на месте. Left на первой карточке по-прежнему открывает меню. Сохраняются составные ключи, выравнивание полного ряда и фокус D-pad.
- Короткий OK в каталоге Movies/Series оставляет задник и сведения о выбранном фильме на месте; ряд постеров сдвигается вниз за границы viewport за 280 мс, под описанием появляются «Смотреть», «Трейлер», «Избранное». Фокус на первом доступном действии, Back возвращает сетку и исходную карточку. Пока действия открыты, сетка не принимает фокус, её дополнительные TMDB-запросы приостановлены. Смотреть для фильма запускает прежнее воспроизведение, для сериала открывает прежний выбор сезонов/эпизодов; долгий OK сохраняет контекстное меню. Избранное использует существующий LibraryRepository и оригинальный VodKey, с индикацией состояния.
- Трейлер берётся из TMDB append_to_response=credits,videos, только YouTube Trailer с валидным 11-символьным ID, предпочтение official. При нажатии открывается внешнее приложение через ACTION_VIEW, без извлечения потоков или передачи API-ключа. Если трейлера нет, кнопка неактивна; ошибка открытия показывается. Встроенный YouTube-плеер не реализован. TTL 10 минут, постоянный кеш не добавлен. RU/DE/EN. Тесты выбора трейлера и перехода на следующий ряд. Новый CI и аппаратная проверка анимации, фокуса и доступности YouTube не подтверждены.


## Общий интерфейс — без верхней шапки
- По запросу пользователя удалена глобальная строка LunaApp (hamburger, название раздела, шестерёнка, LUNA TV) во всех browse-разделах TV/Movies/Series/Favorites/History. Контент занимает весь доступный экран с прежними внешними отступами и оформлением панели; внутренние строки плейлиста/поиска, телегид, боковые меню, заголовки диалогов/настроек и fullscreen OSD остаются. Не добавляются видимые кнопки взамен.
- Навигация: существующие MENU/OPTIONS и SETTINGS, Left из первой колонки к группам, Left из групп к главному меню; Back в корне открывает главное меню, внутренние BackHandler имеют приоритет. Настройки доступны в главном меню. Вместо удалённой кнопки стартовый fallback focus target — сам контейнер содержимого, без видимого элемента. При отсутствии фокуса после загрузки/смены раздела/закрытия панели запрашивает фокус и Enter в дочерний элемент; не перехватывает направления у активной дочерней карточки. Проверка на TV обязательна, особенно пустые и загружаемые экраны и восстановление фокуса после меню. Предыдущий CI 48196279914 success; новый CI не подтверждён.


## VOD — пропорции после удаления шапки
- Высота полного ряда зависит от ширины семи карточек, внутренних отступов и исходной пропорции постера 2:3, а не от всей оставшейся высоты; дополнительная высота отдана метаданным. При недостатке места резервируем до 210 dp (не более 48% области) под информацию и используем Fit для постеров в каталоге, без обрезки; подробная карточка сохраняет прежний Crop. Один полный ряд, рейтинг поверх постера и однострочная подпись сохранены. Тесты ширины/высоты и ограничений.
- Информационная область: боковые отступы 20 dp, верхний 14 dp, расстояние между строками 6 dp, увеличены межстрочные интервалы, перед описанием дополнительно 4 dp. Панель действий сдвинута вниз на 24 dp от начала области сетки и вправо на 28 dp. Анимация, фокус, поиск, TMDB не изменены. Размеры выбраны по скриншоту пользователя, требуется проверка на TV; новый CI не подтверждён.


## VOD — небольшой видимый следующий ряд
- Панель Смотреть/Трейлер/Избранное: отступ слева 40 dp, сверху 40 dp (ранее 28/24). Основной ряд сохраняет рассчитанную по ширине высоту и пропорции; при наличии свободного места под ним показывается 8–28 dp верхней части следующего ряда, с градиентным затемнением от 15% до 90% к нижнему краю (эффект глубины, не буквальное отражение). При недостатке места preview отключается, чтобы не отнимать резерв метаданных. Высота viewport фиксирована при смене фокуса; bottom padding равен gap+peek, чтобы последний ряд можно было выровнять по верхнему краю, без хвостов предыдущего. На последнем ряду нет искусственных карточек. Сетка и градиент выезжают вместе при OK. D-pad, пагинация и TMDB TTL не изменены. Добавлен тест расчёта peek. Предыдущий CI 48198629327 success, новый CI/TV-проверка не подтверждены.


## VOD — независимый предпросмотр следующего ряда
- По отчёту пользователя при прокрутке через ряд появлялись обрезки названий предыдущего ряда. Основная lazy grid снова занимает высоту ровно одного ряда, без нижнего padding. Нижняя полоска 8–28 dp теперь отдельная декоративная строка из элементов строго следующего ряда, с тем же затемнением; не участвует в фокусе/автопрокрутке. Основная сетка и preview анимируются вместе. D-pad вверх/вниз явно переводит на нужный индекс, сохраняет колонку при возможности, учитывает последний неполный ряд/дозагрузку. Выравнивание наблюдает поздние изменения scroll offset; прежний Right wrap сохранён. TMDB обогащает также максимум семь элементов нижнего preview, тот же ограниченный RAM cache/TTL. Тесты следующего ряда и вертикальной навигации. CI предыдущего коммита не дошёл до компиляции из-за недоступного KSP plugin; новая сборка и TV-проверка не подтверждены.


## VOD Series — сезоны и эпизоды под действиями
- «Смотреть» у сериала открывает существующий EpisodeBrowser непосредственно под кнопками (горизонтальные сезоны и лента эпизодов 16:9). Сохраняются метаданные, задник, выбранный VodKey, анимация скрытого каталога. При фокусе сериала после 300 мс запрашиваются seasons у провайдера; число уникальных доступных сезонов отображается после года в синей строке (локализованные plurals RU/DE/EN). Не подставляется общий счётчик TMDB; результат запроса используется и для EpisodeBrowser, без повторного запроса при открытии; при ошибке число не показывается, предусмотрен retry. При готовности сезонов фокус на текущем сезоне, Down с действий к сезонам, Up обратно к «Смотреть», Down к эпизодам и Up обратно. OK на эпизоде запускает его через исходный onPlay. Back сначала закрывает эпизоды, затем действия. При малой высоте кнопки в раскрытом списке серий используют компактный верхний отступ 24 dp, область действий/серий может прокручиваться вертикально. Фильмы и подробный экран из контекстного меню сохраняют поведение. CI предыдущего коммита 48201497341 success; новый CI и TV-приёмка не подтверждены.


## VOD Series — сезоны заменяют ряд действий
- По уточнению пользователя при «Смотреть» ряд Смотреть/Трейлер/Избранное исчезает, на его месте горизонтальный выбор сезонов, ниже — эпизоды. Нет вертикальной прокрутки всего блока. Единый верхний отступ для обоих состояний (до 56 dp по доступной высоте), 52 dp слева; ширина карточек эпизодов адаптируется к остаточной высоте с сохранением 16:9. Back восстанавливает кнопки и фокус на Смотреть, затем возвращает каталог. Up на сезонах не ведёт к удалённой кнопке, Down на эпизодах не выводит из панели. Loading/empty/retry получают отдельный фокус. Число сезонов, фон, метаданные, пагинация и запуск эпизода прежние. Фильмы сохраняют 56 dp и прежнее поведение. Тест расчёта размеров; CI предыдущего коммита 48202816164 success, новый CI/TV-проверка не подтверждены.


## VOD Series — границы фокуса, возврат из плеера, очередь сезона
- Сезоны остаются в одном горизонтальном LazyRow; на первом/последнем сезоне Left/Right блокируются, без перехода на поиск. Вертикальный фокус inline ограничен сезонами/эпизодами; при отсутствии эпизодов Down не покидает сезоны. У эпизодов также ограничены края загруженной ленты. Состояние раскрытого сериала, сезона и последней запущенной серии хранится в RAM viewport, переживает fullscreen; при возврате догружает страницы до сохранённой серии и восстанавливает фокус. Back из inline-сезонов сразу закрывает раскрытую карточку и возвращает каталог. Большой активный feed не удаляется при переходе в плеер. Фильмы при запуске закрывают раскрытые действия.
- SeriesEpisodeQueue/SeriesPlaybackQueue передают плееру ленивую очередь строго выбранного сезона, с проверкой исходного VodKey, родительского сериала и номера сезона на каждой странице, защитой от циклов. При FINISHED/ENDED автоматически открывается следующая серия с начала, в том же fullscreen/session; историю предыдущей серии сохраняет PlaybackOwner. После последней серии остаётся штатное состояние окончания. Никакого перехода на следующий сезон, автоперехода при ошибке, повторного открытия после Back или предварительной передачи URL. При ошибке поиска следующей серии показывается уведомление. Автопереход обновляет сохранённую позицию возврата. Тесты очереди/границы сезона; новая сборка и TV-приёмка пока не подтверждены.


## Player — естественное завершение без диалога Stop
- Удалён диалог естественного окончания из общего PlayerSurface. FullscreenPlayer при FINISHED/ENDED сначала пытается продолжить очередь текущего сезона, а если следующего эпизода нет (или очередь недоступна), выходит по штатному onExit. Фильм возвращается в каталог/предыдущий экран, архив — к live как при Back (если невозможно, onExit). Защита от устаревшего launch и повторно запущенной сессии сохранена. При ошибке потока остаётся отдельный диалог с Повторить/Назад, без кнопки Stop; ручная остановка через OSD/пульт сохранена. Проверка на TV и новый CI не подтверждены.


## TMDB — управляемое обогащение каждого плейлиста и стабильные постеры
- По запросу пользователя глобальный ключ TMDB остаётся общим, настройки полей — per-sourceId (DataStore luna_tmdb, без изменения Room). Настройки → Плейлисты → раскрыть конкретный плейлист → Обогащение TMDB: master toggle и три режима для названия, постера, задника, описания, рейтинга, года, жанров, длительности, актёров, режиссёров и трейлера. По умолчанию название только provider, остальные поля missing-only; 0/некорректный рейтинг, невалидный URL и пустой текст считаются отсутствующими. В комбинированном каталоге политика определяется исходным VodKey.sourceId. Политика применяется и на подробном экране. ID/наличие/эпизоды/плейбек никогда не подменяются. RU/DE/EN. Сброс и удаление настроек с плейлистом. Выбранные режимы — конфигурация, не кеш данных.
- В сетке один и тот же путь выбора метаданных для всех карточек независимо от фокуса; сырой ответ TMDB маскируется по политике и проверенным provider данным. При стабильном фокусе детали провайдера проверяются перед TMDB; результат деталей удерживается в ограниченном RAM working set. TMDB-запрос сетки только при необходимости постера/рейтинга, выбранной карточки — при необходимости любого разрешённого поля. Если все разрешённые поля заполнены, TMDB не запрашивается. API details возвращает пакет данных; выбор отдельных полей означает фильтр применения, а не отдельный HTTP endpoint каждого поля. Рабочие результаты ≤128, 10 мин до повторной проверки; истечение TTL не сбрасывает видимое изображение, просроченные невидимые данные удаляются. Не очищать метаданные при простом перемещении фокуса/открытии меню. RemoteArtwork поддерживает сохранение декодированного bitmap для того же VodKey/config до успешного обновления и синхронный RAM hit. Данные разных карточек/конфигураций не удерживаются в одном visual slot. RAM bitmap 16 MiB, 3 загрузки, TMDB 10 мин, без файлов. Глобальный выбранный язык применяется к API. Плавная анимация смены задника, статистика запросов и отдельное обогащение сезонов/эпизодов — дальнейшие этапы; доступный по синтаксису, но не загружающийся provider URL пока не является missing. Тесты правил и сохранения per-source настроек добавлены; CI и TV ещё не подтверждены.
- Уточнение: единый фон удерживает предыдущий кадр только до готовности нового (после 300 мс стабильного выделения); при отсутствии/ошибке нового фона очищается. Карточка не удерживает чужой bitmap; raw match привязан к фактической идентичности запроса (provider IDs либо title/year), не продлевается при свежем RAM hit. Плавный crossfade ещё не добавлен.


## VOD — исправление открытия категорий при переходе к левой карточке
- В общей сетке Movies/Series обычный Left перемещает Compose focus на KeyDown; KeyUp может прийти уже на крайнюю карточку. Открытие категорий, перенос через правую границу и вертикальная навигация теперь требуют совпадающего начального перехваченного KeyDown (VodKey, native keyCode, downTime). Автоповтор после перемещения не создаёт новый edge gesture, отменённый/чужой KeyUp не выполняет действие. Категории открываются только отдельным нажатием Left, начатым на первой карточке ряда. Добавлены регрессионные тесты; сборка и TV-проверка не подтверждены.


## TMDB — сезоны/эпизоды и плавный задник
- Один запрос TV season details после строгого сопоставления родительского сериала (typed TMDB/IMDb или уникальное title/year), только для активного сезона и если нужно хотя бы одно разрешённое поле сезона/загруженных эпизодов. Официальный формат https://developer.themoviedb.org/reference/tv-season-details . Проверяются season_number, show_id при наличии, уникальный положительный episode_number; TMDB response не расширяет provider feed. Данные сезонов и эпизодов только описательные; VodSeason provider metadata по умолчанию пусты, provider playback keys, список сезонов, порядок, очередь и resume не меняются. Тот же mutex/backoff, 1 MiB JSON, до 512 эпизодов в ответе, RAM LRU до 8 сезонов/1024 эпизодов, TTL 10 мин включая 404; без диска. При неподдерживаемом/ошибочном ответе fallback на provider. Настройки плейлиста распространяются на поддерживаемые поля сезона/эпизода; отдельное поле «Кадры эпизодов» missing-only по умолчанию. Название по умолчанию только provider. Сезон: название, постер, описание, год, оценка. Эпизод: название, кадр, описание, оценка, год, длительность, guest cast и режиссёры. Информация активного сезона/выделенного эпизода в фиксированном верхнем блоке; основной фон остаётся сериала, эпизоды получают свои кадры и оценку без изменения размеров. В старом подробном экране используется тот же loader и правила. RU/DE/EN. Нет отдельных HTTP-запросов на каждый эпизод. 
- Общий backdrop: debounce 300 мс, после готовности bitmap переход 300 мс (crossfade, не более двух bitmap слоёв), сохраняем предыдущий кадр пока загружается новый. При отсутствии изображения плавное затухание; отмена запроса при смене фокуса/настроек. Постеры без crossfade, стабильная политика предыдущего этапа. Добавлены тесты проверки parent/season/episode, TTL, маскирования и отсутствия TMDB-подмены доступности. Аппаратные тесты и новый CI пока не подтверждены.

- Xtream episode info сохраняет также предоставленные провайдером year/rating/cast/director, чтобы режим missing-only не заменял уже имеющиеся значения. Неподтверждённые или отсутствующие данные не выдумываются.


## VOD — упреждающая подготовка карточек
- Единый bounded preparation pipeline: данные провайдера, разрешённые поля TMDB и прогрев постера завершаются перед публикацией карточки. Нет отдельного обогащения на каждую смену горизонтального фокуса. Приоритет выделенной записи и соседей (Left/Right/Up/Down), текущий/следующий/предыдущий загруженные ряды, максимум 21 запись. Без массового импорта и без запроса за пределами уже загруженных страниц. Предзагрузка деталей фильмов; для сериалов запросы тяжёлого series-info ограничены ближайшими позициями. Таймауты этапов 1.8s provider/1.8s TMDB/1.2s poster. При входе в категорию ждём подготовку текущего ряда максимум 3.5s, затем незавершённые карточки с нейтральной заглушкой, без промежуточного постера provider; фокус не блокируется на медленной сети. Публикуем подготовленный snapshot целиком; рабочие записи до 128, очистка невидимых по 10 мин; не обновлять видимые карточки по таймеру. Прогрев до трёх соседних задников с общим существующим лимитом 3 загрузок/16 MiB, смена готового фона сразу с crossfade. Bitmap cache не подставляет менее приоритетное изображение до подтверждения ошибки первого URL. Нет дискового кеша. Скорость реального сервера ограничивает готовность; TV-проверка и CI необходимы.

- Уточнение подготовки: первый ряд имеет приоритет перед соседними рядами до завершения стартового ожидания; series-info, отложенный для дальнего сериала, уточняется при стабильном выделении, не меняя опубликованный постер/задник. Временное уточнение ≤16 записей/10 мин. Прежний debounce загрузки списка сезонов сохранён.

- Прогрев постеров допускает до трёх структурированных дочерних задач одновременно с последовательной подготовкой метаданных; общий ArtworkLoader по-прежнему ограничивает фактические HTTP/decode тремя. При смене ряда/категории дочерние задачи отменяются вместе с родительской.
