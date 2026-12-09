package app.lunatv.core

enum class RemoteBindingAction {
    OPTIONS, INFO, PLAY_PAUSE, STATISTICS, AUDIO, SUBTITLES, NONE, SETTINGS,
    CHANNEL_LIST, GUIDE, LAST_CHANNEL, NEXT_CHANNEL, PREVIOUS_CHANNEL
}

/** Directional mappings are only used during full-screen live TV.
 * Browsing, dialogs and finite media keep their own navigation/seek semantics. */
enum class RemoteButton(val defaultAction: RemoteBindingAction,
                        val defaultHold: RemoteBindingAction? = null,
                        val liveOnly: Boolean = false) {
    MENU(RemoteBindingAction.OPTIONS), INFO(RemoteBindingAction.INFO),
    RED(RemoteBindingAction.NONE), GREEN(RemoteBindingAction.NONE),
    YELLOW(RemoteBindingAction.NONE), BLUE(RemoteBindingAction.NONE),
    AUDIO(RemoteBindingAction.AUDIO), SUBTITLES(RemoteBindingAction.SUBTITLES),
    GUIDE(RemoteBindingAction.GUIDE),
    CHANNEL_UP(RemoteBindingAction.NEXT_CHANNEL),
    CHANNEL_DOWN(RemoteBindingAction.PREVIOUS_CHANNEL),
    SETTINGS(RemoteBindingAction.SETTINGS),
    OK(RemoteBindingAction.CHANNEL_LIST, RemoteBindingAction.LAST_CHANNEL, true),
    UP(RemoteBindingAction.NEXT_CHANNEL, liveOnly = true),
    DOWN(RemoteBindingAction.PREVIOUS_CHANNEL, liveOnly = true),
    LEFT(RemoteBindingAction.GUIDE, RemoteBindingAction.INFO, true),
    RIGHT(RemoteBindingAction.OPTIONS, RemoteBindingAction.SETTINGS, true);

    val defaults get() = RemotePressActions(defaultAction, null, defaultHold)
}

object RemoteBindings {
    fun decode(button: RemoteButton, value: String?): RemoteBindingAction =
        RemoteBindingAction.entries.firstOrNull { it.name == value } ?: button.defaultAction

    /** Missing preference uses the new default; explicit NONE disables a default hold. */
    fun decodeOptional(button: RemoteButton, gesture: RemoteGesture, value: String?): RemoteBindingAction? {
        val fallback = if (gesture == RemoteGesture.HOLD) button.defaultHold else null
        return if (value == RemoteBindingAction.NONE.name) null
            else RemoteBindingAction.entries.firstOrNull { it.name == value } ?: fallback
    }

    /** Informational OSD is non-modal. Controls, guide, pickers and seek preview own navigation. */
    fun acceptsPlayerBindings(windowFocused: Boolean, modal: Boolean, controls: Boolean,
                              pendingSeek: Boolean, waiting: Boolean, terminal: Boolean,
                              live: Boolean, infoVisible: Boolean): Boolean =
        windowFocused && !modal && !controls && !pendingSeek && !terminal &&
            (!waiting || live) && (!infoVisible || live)

    fun resolve(button: RemoteButton, configured: RemoteBindingAction, overlayOpen: Boolean, busy: Boolean): RemoteBindingAction? =
        if (overlayOpen || busy) null else configured
}
