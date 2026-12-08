# EPG — первый реальный срез

## Справочные реализации

Изучены исходные файлы, не только README. В Luna не перенесён сторонний исходный код.

| Проект / файл | Лицензия по GitHub metadata | Вывод для Luna |
|---|---|---|
| [Tiviate XmltvParser](https://github.com/ivzaislu/tiviate/blob/feature/stalker-vod-series/core/src/main/kotlin/app/tiviate/core/xmltv/XmltvParser.kt) | GPL-3.0 | Потоковый разбор, отбор нужных каналов и пересечения временного окна. |
| [Tuneline XmltvImporter](https://github.com/ivzaislu/tuneline/blob/main/app/src/main/java/io/github/nishankk18/tuneline/provider/epg/XmltvImporter.kt) | GPL-3.0 | Пакетное сохранение, ограниченное окно, сдвиг времени, отдельное сопоставление ID. |
| [Kodi IPTV Simple Epg.cpp](https://github.com/kodi-pvr/pvr.iptvsimple/blob/Q/src/iptvsimple/Epg.cpp) | GPL-2.0 | GZIP, временные окна, сдвиг, варианты сопоставления ID. |
| [Android TV Program Guide](https://github.com/egeniq/android-tv-program-guide/blob/master/library/src/main/java/com/egeniq/androidtvprogramguide/ProgramGuideManager.kt) | Apache-2.0 | UTC, временное окно и обрезка ячеек; сохраняем уже существующий Compose GuideScreen. |
| [Telly EpgRefresher](https://github.com/johnpc/telly/blob/main/app/src/main/java/com/johncorser/telly/features/epg/EpgRefresher.kt) | Не подтверждена | Раздельное управление свежестью и обновлением источников. |
| [StreamNator XmltvParser](https://github.com/Sewer2K/StreamNator/blob/main/app/src/main/java/com/streamnator/app/util/XmltvParser.kt) | Не подтверждена | Потоковый XML parser; UTC offsets не следует удалять строковой заменой. |

Собственная реализация SAX, без новых библиотек, без копирования ресурсов или GPL-исходников.

## Реализовано

- XmltvParser: строгие даты (12/14 цифр, числовое UTC-смещение, без смещения UTC), точное регистрозависимое сопоставление tvg-id, EPG shift, пересечение окна; ограничения decoded bytes, глубины, числа записей, текста; отклонение DTD/entity declarations. Записи без достоверного stop пропускаются.
- XmltvHttpLoader: plain XML/gzip magic, 64 MiB wire / 128 MiB decoded, total timeout 300 s, до пяти redirect, запрет HTTPS→HTTP, отмена активного Call. Не отправляет cookie/Authorization или playlist User-Agent; ошибки не включают URL/сырое XML.
- CatalogReader: URL override имеет приоритет; иначе первый корректный URL из опубликованного M3U header; tvg-id читается по поколению каталога, не по названию. Перед публикацией загруженного результата конфигурация перепроверяется.
- XmltvGuideRepository: до 50 запрошенных каналов, окно плюс 4 часа, один snapshot в памяти на время открытия Guide, TTL 15 минут на следующем запросе, максимум 4000 совпавших передач, текст до 2048 символов. Публикация snapshot только после успешного EOF. Старый snapshot не заменяется при ошибке; но при промахе/истечении TTL ошибка видна в UI, stale fallback пока нет.
- CatalogScreen передаёт реальный репозиторий в существующий GuideScreen. Сетка, Now/Next в текущем временном окне, описания и локализованные состояния используют существующий интерфейс. Демонстрация по-прежнему только opt-in debug.

## Ограничения / следующий этап

Первый срез не является полноценным фоновым EPG importer. Room остаётся v5: схемы/данные не изменены. При переходе между наборами каналов, назад во времени или по истечении TTL может заново загружаться весь XMLTV. После закрытия экрана кеш теряется. Данные не появляются автоматически в OSD. Для больших каталогов нужен отдельный Room EPG storage, индексы по source/channel/time, staging generation с атомарным publish и сохранением старого usable cache, общее обновление источника вне UI, ручной refresh, поддержка нескольких EPG URL, явные статусы и последующая интеграция Now/Next в player/catalog. Без DTD не все стандартные XMLTV файлы поддерживаются; безопасная обработка обычного внешнего объявления DTD и вывод stop из следующего start требуют отдельной реализации и тестов. Нет name fallback, ручного маппинга, archive/catch-up или автоматического планировщика.

Тесты: JVM XmltvParserTest и XmltvHttpLoaderTest, Android/Robolectric CatalogReaderTest с MockWebServer. CI проверяется отдельно от физического Android TV; скорость и Android SAX compatibility на реальном API 30 не подтверждены. APK в CI не собирается.


## Второй этап: постоянное хранилище EPG

Этот раздел заменяет ограничения первого memory-only этапа. EpgCacheDatabase — отдельная Room v1 база luna-epg.db, восстанавливаемый кеш, не пользовательские данные. Schema export выключен только у кеша; LunaDatabase и сохранённые схемы v5 не изменены. CacheStore общий для приложения. Ключ совместимости включает source ID, published catalog generation, URL и EPG shift (хеш). При удалении источника фоновой coroutine app scope удаляет его EPG строки; обновление каталога делает старый fingerprint недоступным до обновления EPG.

- Один HTTP/XMLTV импорт на источник для всех tvg-id, независимо от группы и видимых строк. Окно 16 суток (±8 суток вокруг текущего времени, если requested window помещается; иначе вокруг начала запроса), 500k matched programmes, 64 MiB wire/128 MiB decoded, поля до 2048 chars. Пакеты до 500 строк в staging generation, не весь XML в RAM.
- Смена pointer и удаление старого поколения в одной транзакции после успешного EOF и перепроверки конфигурации. Неудачный импорт удаляет staging; старый совместимый snapshot остаётся доступен, пустой refresh не перезаписывает существующий покрывающий окно snapshot.
- Индексированный SQLite запрос по source/generation/channelId/startMs, пересечение интервала, до 512 передач на канал; GuideScreen запрашивает до 50 каналов. Кеш переживает закрытие экрана и перезапуск процесса. TTL 6 h проверяется при запросе, не фоновый таймер. Ручной refresh и локализованные статусы no source/stale; после неудачи compatible stale fallback и 15 min in-process backoff (ручной refresh обходит его).
- Тесты: MockWebServer/Room для загрузки, смены канала/окна без повторного HTTP, stale fallback, backoff; отдельные тесты atomic rollback, duplicate row, reopen и prune. CI и фактические TV измерения фиксируются отдельно. Оставшиеся ограничения: нет периодического фонового обновления, OSD/preview Now/Next, multiple URLs, mapping по имени, archive, безопасного принятия DTD или вывода отсутствующего stop. Первый запуск большого источника всё ещё требует загрузки и полного streaming parse; аппаратные сроки/размер базы не измерены.


## Третий этап: auto refresh и Now/Next

Заменяет прежние ограничения отсутствия автообновления и Now/Next вне телегида. EpgService выполняет source-wide refresh в coroutine при STARTED lifecycle, не на UI thread. По одному enabled published M3U source за проход, стартовая задержка 3 s, проверки каждые 15 min, 6 h TTL; изменение списка/generation отменяет текущий проход. При отсутствии cache первичная ошибка тоже получает 15 min backoff; ручной refresh обходит ограничение. Фоновая работа вне активного приложения отсутствует. Now/Next читает совместимый опубликованный generation в DB transaction, без сети и ожидания import mutex; ref/config перепроверяются. 24 h lookahead, GuidePolicy, polling 15 s при видимости блока, сброс при смене ref. Каталог, preview, fullscreen OSD и телегид из PlayerGuidePanel подключены к общей базе. Не реализованы EPG progress indicator, настройки частоты, multiple URL, name/manual mapping, безопасное внешнее DTD и missing stop, архив. Новые Robolectric/MockWebServer tests проверяют source refresh, current/next boundary, read-only path/no network, staging isolation, invalidation, retry without cache. Реальная аппаратная проверка остаётся отдельной задачей.


## Четвёртый этап: совместимость XMLTV и несколько feeds

- Простой внешний SYSTEM doctype tv в первых 8192 байтах ASCII-compatible prolog удаляется перед SAX. Декларация не загружается с сети/диска; internal subset/прочие DTD и неизвестные entities отклоняются. Нет поддержки произвольных DTD или UTF-16 DTD. Безопасность проверяется JVM тестами, реальный Android TV ещё отдельно.
- Отсутствующий stop выводится из следующей записи того же точного channel ID при строго возрастающем start и разнице не более 12 h. Некорректный явный stop не исправляется; последний открытый programme пропускается. Bounded pending map (4096) и текущие XML limits; это не сортировка произвольного XML.
- Все уникальные HTTP(S) URL из опубликованного M3U header (до 32), single explicit override заменяет их. Один staging generation, ordered first nonempty feed per channel, последующие только для ещё не покрытых IDs. Все необходимые загрузки успешны или вся попытка откатывается, предыдущий совместимый кеш сохраняется. Общие 300 s и 500k matched; byte limits per feed. Fingerprint v2 включает порядок URL и shift, поэтому v1 cache требует повторного импорта; база источников и схема EPG не меняются.
- Тесты: внешняя декларация без доступа к файлу, отказ internal subset и неизвестных entities, missing-stop boundaries, multi-feed priority/dedup/atomic failure и override. Предыдущий этап f127359 успешно прошёл CI 47700598649. Итоговый CI нового этапа и аппаратные измерения отдельно. Настройки, ручное сопоставление, несколько ручных URL, progress и архив остаются открытыми.


## Пятый этап: настройки телегида

Пункт GUIDE перенесён из planned в активные настройки. GuidePreferences хранится в существующем DataStore: auto refresh (default on), TTL 1/3/6/12/24 h (default 6), Now/Next и прогресс текущей передачи (default on). Изменение auto/interval перезапускает активный цикл refresh; off отменяет автоматический проход, но сохраняет загрузку при открытии Guide и ручное обновление. Проверка свежести каждые 15 min во время STARTED. Настройки TTL используются и UI guide, и service. Прогресс рисуется на основе wall-clock/UTC programme interval, не является seekbar и не подразумевает timeshift.

GuideSettingsScreen: выбор опубликованного M3U, время последнего совместимого snapshot, force refresh с результатом (ready/stale/no source/error), отдельная очистка EPG выбранного источника с подтверждением. Очистка синхронизируется с импортом, не удаляет каталог, историю, избранное; следующее авто- или on-demand обновление может снова заполнить кеш. Из настроек доступен переход к редактированию плейлистов, где остаются существующие EPG URL и time shift. Несколько ручных URL и ручное сопоставление каналов пока не реализованы. RU/DE/EN; тесты нормализации, TTL, force, clear. Базы и зависимости без изменений. Аппаратное управление пультом и итоговый CI проверяются отдельно.


## Шестой этап: управление URL непосредственно в телегиде

Settings → GUIDE → Управление источниками EPG → выбрать M3U → Добавить источник EPG. Можно настроить даже сохранённый, ещё не импортированный или выключенный M3U; загрузка передач требует опубликованного enabled Live каталога. До 32 уникальных HTTP(S) URL, редактирование, удаление и перемещение, host-only labels (полный URL только в поле редактирования). Manual feeds хранятся упорядоченным списком в DataStore отдельно от воспроизводимого кеша; изменение списка не инвалидирует каталог и не трогает credentials, история/избранное сохраняются. Null = прежний single override или header; empty = только M3U header (даже при прежнем override); nonempty = manual list replaces header. Добавление в legacy mode сохраняет старый явный override, но не автоматические URL. Порядок входит в fingerprint; смена списка запускает новый автоматический проход при enabled auto, иначе ручной refresh/on-demand. Старый несовместимый кеш не показывается. Удаление последнего ручного URL включает header-only; отдельная команда возвращает legacy mode. Удалённые playlist IDs очищаются. Сдвиг пока редактируется в playlist settings. Тесты приоритета, validation, fingerprint и доимпортной настройки. Ручной mapping и аппаратные проверки ещё открыты.


## Исправление: глобальная EPG, не привязанная к плейлисту

Предыдущий раздел про per-playlist manual feeds заменён этой архитектурой. Настройки → Телегид → Управление источниками EPG → Добавить источник EPG: глобальный список без выбора плейлиста. Можно загрузить EPG даже без каталога. При непустом глобальном списке все плейлисты используют один общий Room snapshot; XMLTV импортирует все channel IDs в пределах прежних лимитов, по UTC, fingerprint только по URL order. Сдвиг существующего плейлиста применяется при чтении, не дублирует импорт. Новый/переимпортированный плейлист сразу может использовать соответствующий tvg-id. Удаление плейлиста не удаляет глобальные URL/EPG. Старые ручные списки объединяются в порядке ID плейлистов, до 32 уникальных URL; при первом сохранении нового списка legacy key удаляется. Если глобальных URL нет, сохранён прежний автоматический fallback из M3U header/legacy override; он по-прежнему per-source. Приоритет первого feed по channel ID, последующие дубли сканируются и входят в aggregate лимит. Общие refresh/last update/clear в Settings. Тест загрузки до каталога и повторного импорта без сети. Аппаратные тесты и итоговый CI отдельно.


## Сопоставление каналов общего EPG

XMLTV channel/display-name импортируется вместе с programme. EPG cache v2 (disposable, rebuild only) хранит alias index per generation, включая raw ID для каналов без деклараций. Первый feed с programme для ID определяет его aliases. Matching global: explicit manual override (missing target remains unmatched), exact case-sensitive tvg-id with programmes, then unique normalized tvg-name/title vs display-name. Unicode NFKC, casefold via ROOT lowercase and punctuation/whitespace normalization; no stripping HD/region/language, no fuzzy guessing; ambiguous matches remain empty. Каталог: контекстное меню канала → Назначить EPG каналу → поиск имени/ID, до 100 результатов, выбор/сброс automatic. Mapping persists in DataStore by stable mediaId, independent of cache and generation; may require reassignment if stable identity changes. Max 10000 overrides. No new main DB schema; separate cache v2 rebuild on upgrade. Global sources only; legacy M3U fallback still exact IDs. No programme networking for mapping search. Tests cover aliases, ambiguity, manual precedence/reset, no duplicate downloads. Device/CI checks separately.

Дополнительные ограничения: накопление channel metadata одного feed ограничено 8 млн символов; при превышении импорт отменяется с сохранением прежнего совместимого snapshot. Нормализация сохраняет знак + (например, time-shift +1), не обрезает длинное имя для автоматического совпадения. Возврат фокуса после ручного назначения происходит на исходный канал.


## Nonblocking guide reads and publication updates

GuideScreen loads the compatible published window separately from its refresh effect. Reading a complete batch uses one SQLite transaction with the generation pointer; no import mutex or networking in cachedSchedules. Old rows remain visible during refresh; new generation is re-read when EpgCacheStore revision advances after successful commit or clear. Staged data and failed publications do not emit revision. Source URL and mapping changes invalidate the UI read; new global imports no longer cancel on unrelated catalog generation changes. Existing blocking schedules contract retained for explicit refresh and tests. Cache/schema unchanged; no TV benchmark yet. Tests hold the import mutex while reading old/new published rows and verify staging invisibility.

Now/Next also observes cache publication and global feed configuration, in addition to mapping and periodic time ticks. Clearing cache no longer leaves the guide in perpetual loading state when no refresh is active. UI retains existing compatible schedule across a successful cache publication.


## EPG diagnostics
Logcat tag LunaEPG (INFO) emits lifecycle and bounded 2-second download/parser counters independently of the general diagnostic toggle. EPG_CACHE_HIT detail remains opt-in. EPG_REFRESH_START/FEED_START/HTTP_PROGRESS/PARSE_PROGRESS/FEED_DONE/PUBLISH/REFRESH_DONE and failure/cancel/backoff/policy events use only numeric metrics and fixed names; HTTP code and failure code (1 invalid URL, 2 HTTP status, 3 redirect, 4 wire limit, 5 encoding, 6 timeout, 7 network, 8 XML/processing, 9 empty body, 10 zero programmes, 0 other) never include raw URLs, XML content or exception messages. Settings shows global URL count, published programme/channel counts and current/last attempt progress. Empty first global import fails instead of publishing fresh empty cache. Existing all-or-nothing multi-feed behavior is unchanged; independent feeds are the next step. Actual provider/device verification pending.


## Large-feed import performance
Observed TV trace: 882025/42113586 wire bytes after 84.659 seconds, 28102 staged programmes, no publication yet; streaming parser and storage backpressure prevented interpreting that as network throughput. The new importer downloads into a private, bounded cache-directory spool (64 KiB buffers), closes HTTP before parsing, uses 64 KiB gzip input, deletes the spool after success/failure/cancellation and removes orphan temp files at next import. Separate 15-minute download and 15-minute processing timeouts per feed; 20-second socket read timeout retained, outer 60-minute budget checked before each feed. Direct strict Gregorian numeric timestamp conversion avoids regex/formatter allocation; out-of-window programmes do not allocate title/desc; SHA-256 instance reused per thread without changing digest encoding. Batches up to 2000 rows or 1M text characters, 128 MiB free-space checks during download and periodic writes. Global limits raised to 768 MiB decoded per feed and 2M aggregate matched programmes (legacy limits unchanged); wire cap 64 MiB retained. Error 11 = local storage failure/low space. EPG_DOWNLOAD_DONE exposes DOWNLOAD_MS; EPG_FEED_DONE exposes DOWNLOAD_MS, PARSE_MS (includes storage and metadata), STORAGE_MS (programme batch writes only). Global imports remain atomic and sequential; no independent source publish in this patch. Speedup must be measured on same hardware/source; no claimed multiplier yet.


## Activity lifecycle and idle screen fix
Real TV log: operation 1 canceled after 346913 ms and 350136 staged entries; operation 2 began in the same process, with no published cache. MainActivity now applies FLAG_KEEP_SCREEN_ON while visible (including settings and browsing); this is not a wake lock and does not override system power policy. EpgCacheStore accepts an application-owned SupervisorJob/IO scope. EpgImportCoordinator single-flights refresh by configuration fingerprint, lets Activity/screen waiters cancel without canceling the actual job, and joins in-flight work even for manual refresh. Auto scheduling remains STARTED-only, so new periodic tasks do not start while app is backgrounded; running tasks can complete while process lives. Configuration is revalidated before import/publication. No persistence/resume across process death or force-stop yet. Global imports still publish atomically after all feeds; independent per-feed persistence remains future work.


## Long-running XMLTV timeout and bulk insert correction
TV trace on 2fd92cd build: first feed 707357 programmes and 42,113,586 wire bytes, ERROR_CODE=6 at 903193 ms, then discard and retry after 15 min. Replace absolute 15 min parser limit with cooperative 3 min idle watchdog reset by decoded reads and completed programme callbacks; no aggregate wall-clock cutoff. It detects a prolonged gap when parsing returns to a check, not an indefinitely blocked SQLite call. Network deadline (15 min per feed), read timeout (20 sec), cancellation, byte/depth/programme/disk limits remain. Bulk INSERT OR IGNORE with up to 100 rows per statement (800 binds) replaces one statement execution per programme, transaction batches up to 4000 rows or 2M characters. No schema or programme identity change. Progress/failure now includes cumulative PARSE_MS and STORAGE_MS; measured speedup on TV pending. Still atomic across all feeds, no process-death resume.


## Verify channel association after successful import
Settings -> Guide -> Check channel matching uses published cache only, per-playlist metadata pages and actual matching rules. Reports matched/unmatched, manual, exact, unique case-insensitive ID, unique name, ambiguities, invalid manual, channels with at least one overlapping programme in next 24h, actual earliest/latest stored timestamps, and numeric EPG_MATCH_DONE. The latter is not the snapshot's requested window. Unique ASCII case-insensitive ID fallback uses existing sentinel aliases, so no migration or redownload is needed. Manual selection dialog now refreshes after cache publication. Publication log counts unique saved rows and separates parser emissions. No raw URLs or channel titles in logs. No assertion of the real-device mismatch cause yet. Pipeline optimization deferred until matching issue isolated.
