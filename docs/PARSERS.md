# IPTV parsers

Initial Java parser layer. No APK is built by CI.

| Source | Implemented | Not implemented yet |
| --- | --- | --- |
| M3U / M3U8 channel playlists | EXTINF metadata, relative HTTP(S) URLs, groups, EPG URLs, catch-up attributes, VLC user-agent/referer/origin | Inline URL options, file picker, persistent source-level configuration |
| Xtream Codes | Account, categories, live streams, movies, series, episodes, URL generation and network client | Persistent source integration, catch-up URL generation, EPG download/sync |
| Stalker Portal | Handshake/profile session, live categories, pagination and create_link network client; media response parser | Playback integration, provider-specific authorization variants, VOD/series network requests |
| XMLTV | Streaming channels and programmes, XML/GZIP/single-XML ZIP, date offsets, SQLite import and network sync | Language preferences, provider-specific date variants, scheduler and UI |

The M3U client now implements a shared live catalogue contract (`SourceClient`, `IptvSource`), follows at most five redirects, rejects HTTPS downgrade, strips user-supplied headers across origins, bounds the decoded response to 32 Mi characters and rejects empty/HLS playlists. HTTP/import errors have safe messages without credentials. Source IDs are independent of URLs; persistent source registry and provider credentials remain for the storage phase. Existing UI still uses the compatibility load method and current database. MockWebServer tests use local synthetic responses.

M3U8 HLS stream manifests are not channel playlists; Media3 handles HLS playback separately.
XMLTV rejects DTDs (including benign DOCTYPE declarations) to prevent external entity expansion.
XMLTV dates without a timezone are interpreted as UTC. Programmes without a valid explicit stop time are skipped.
The streaming caller should use transactional replacement when storing EPG.
Stalker command strings are not playable URLs until the portal resolves them. Use only a legitimate subscription.
Test data use synthetic providers and reserved example domains. No real credentials are checked in.

CI: `gradle :app:testDebugUnitTest --no-daemon`; no assemble/bundle tasks.
