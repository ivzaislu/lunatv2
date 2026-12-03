# IPTV source layer

The first step is the shared source identity/type and blocking live catalogue contract. Run clients off the UI thread. A successful fetch returns a complete immutable Playlist (channels, discovered EPG URLs, attributes); a failure throws a sanitized SourceException. This permits later transactional updates without replacing existing data on a failed fetch.

M3U is the first implementation. HTTPS and HTTP only, per-request user agent/referer/origin/authorization/cookie options, same-origin redirects retain options, cross-origin redirects strip them, HTTPS downgrade is rejected, at most five redirects, bounded decoded response (32 Mi characters). Existing URL-based import remains compatible. Limits are initial safety defaults and may need tuning for large legitimate catalogues.

No automatic credential forwarding to stream or EPG hosts: per-stream headers are separate. Credentials may still be present in existing playlist URLs in the legacy database; secure storage and persistent source IDs are not implemented in this step. No provider secrets in exception messages. Network clients for Xtream and Stalker, source registry, explicit cancellation, retries, source-specific credential management and transactional EPG persistence remain next. No APK.
