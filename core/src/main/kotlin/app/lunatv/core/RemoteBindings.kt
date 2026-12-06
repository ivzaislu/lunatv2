package app.lunatv.core

enum class RemoteBindingAction { OPTIONS, INFO, PLAY_PAUSE, STATISTICS, AUDIO, SUBTITLES, NONE, SETTINGS, CHANNEL_LIST, GUIDE, LAST_CHANNEL }
enum class RemoteButton(val defaultAction: RemoteBindingAction) { MENU(RemoteBindingAction.OPTIONS), INFO(RemoteBindingAction.INFO),
    RED(RemoteBindingAction.NONE), GREEN(RemoteBindingAction.NONE), YELLOW(RemoteBindingAction.NONE), BLUE(RemoteBindingAction.NONE),
    AUDIO(RemoteBindingAction.AUDIO), SUBTITLES(RemoteBindingAction.SUBTITLES)
}

object RemoteBindings {
    fun decode(button: RemoteButton, value: String?): RemoteBindingAction =
        RemoteBindingAction.entries.firstOrNull { it.name == value } ?: button.defaultAction

    /** Custom actions never steal navigation from an overlay, picker or seek preview. */
    fun resolve(button: RemoteButton, configured: RemoteBindingAction, overlayOpen: Boolean, busy: Boolean): RemoteBindingAction? =
        if (overlayOpen || busy) null else configured
}
