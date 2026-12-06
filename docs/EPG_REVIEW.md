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
