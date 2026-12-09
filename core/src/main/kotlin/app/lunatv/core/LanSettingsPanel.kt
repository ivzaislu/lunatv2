package app.lunatv.core

import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/** Only explicitly implemented sections/operations are dispatched, never reflected properties. */
interface LanSettingsPanel {
    val sections: Map<String, String>
    fun render(section: String, csrf: String): String
    fun update(section: String, fields: Map<String, String>): Boolean
    fun renderQuery(section: String, csrf: String, query: Map<String, String>): String {
        require(query.isEmpty()); return render(section, csrf)
    }
    /** Small status snapshot; null means there is no active operation. */
    fun status(section: String): String? = null
    fun rootSection(section: String): String = section.substringBefore('/')
    fun parentSection(section: String): String? =
        section.substringBeforeLast('/', "").ifEmpty { null }
    fun chrome(): LanPanelChrome = LanPanelChrome()
    fun revision(section: String): String? = null
    fun autoRefresh(section: String): Boolean = false

    companion object {
        fun validSection(value: String): Boolean =
            value.length in 1..220 && value.split('/').all { it.matches(Regex("[A-Za-z0-9_-]{1,128}")) }
        fun escape(value: String): String = buildString {
            value.forEach { append(when (it) {
                '&' -> "&amp;"; '<' -> "&lt;"; '>' -> "&gt;"; '"' -> "&quot;"; '\'' -> "&#39;"
                else -> it.toString()
            }) }
        }
    }
}

/** One bounded, process-memory-only pairing. New login revokes the old one.
 * HTTP does not protect the token from LAN interception. */
internal class LanBrowserSession(private val now: () -> Long = System::nanoTime) {
    internal class Session(val token: String, val csrf: String, val peer: String, val expires: Long)
    private var active: Session? = null
    private val random = SecureRandom()
    private fun secret() = ByteArray(32).also(random::nextBytes).joinToString("") {
        (it.toInt() and 255).toString(16).padStart(2, '0')
    }
    @Synchronized fun issue(peer: String): Session =
        Session(secret(), secret(), peer, now() + TimeUnit.MINUTES.toNanos(30)).also { active = it }
    @Synchronized fun find(cookie: String?, peer: String): Session? {
        val session = active ?: return null
        if (now() - session.expires >= 0L) { active = null; return null }
        val value = cookie?.split(';')?.map { it.trim() }?.filter { it.startsWith("luna_session=") }?.singleOrNull()
            ?.substringAfter('=') ?: return null
        if (session.peer != peer || !java.security.MessageDigest.isEqual(
                value.toByteArray(Charsets.UTF_8), session.token.toByteArray(Charsets.UTF_8))) return null
        return session
    }
    @Synchronized fun clear() { active = null }
}
