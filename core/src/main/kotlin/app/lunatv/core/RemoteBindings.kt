package app.lunatv.core

enum class RemoteAction { OPTIONS, INFO, PLAY_PAUSE, STATISTICS }
enum class RemoteButton(val defaultAction: RemoteAction) { MENU(RemoteAction.OPTIONS), INFO(RemoteAction.INFO) }

object RemoteBindings {
    fun decode(button: RemoteButton, value: String?): RemoteAction =
        RemoteAction.entries.firstOrNull { it.name == value } ?: button.defaultAction

    /** Custom actions never steal navigation from an overlay, picker or seek preview. */
    fun resolve(button: RemoteButton, configured: RemoteAction, overlayOpen: Boolean, busy: Boolean): RemoteAction? =
        if (overlayOpen || busy) null else configured
}
