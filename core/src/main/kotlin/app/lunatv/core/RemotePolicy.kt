package app.lunatv.core

enum class RemoteKey { OK, BACK, PLAY_PAUSE, PLAY, PAUSE, STOP, LEFT, RIGHT, UP, DOWN, OTHER }
enum class RemoteAction { SHOW_OSD, HIDE_OSD, TOGGLE_PLAYBACK, PLAY, PAUSE, STOP, SEEK_BACK, SEEK_FORWARD, EXIT, PASS }

object RemotePolicy {
    fun action(key: RemoteKey, osdVisible: Boolean, seekable: Boolean): RemoteAction = when (key) {
        RemoteKey.BACK -> if (osdVisible) RemoteAction.HIDE_OSD else RemoteAction.EXIT
        RemoteKey.PLAY_PAUSE -> RemoteAction.TOGGLE_PLAYBACK
        RemoteKey.PLAY -> RemoteAction.PLAY
        RemoteKey.PAUSE -> RemoteAction.PAUSE
        RemoteKey.STOP -> RemoteAction.STOP
        RemoteKey.OK, RemoteKey.UP, RemoteKey.DOWN -> if (osdVisible) RemoteAction.PASS else RemoteAction.SHOW_OSD
        RemoteKey.LEFT -> if (osdVisible) RemoteAction.PASS else if (seekable) RemoteAction.SEEK_BACK else RemoteAction.SHOW_OSD
        RemoteKey.RIGHT -> if (osdVisible) RemoteAction.PASS else if (seekable) RemoteAction.SEEK_FORWARD else RemoteAction.SHOW_OSD
        RemoteKey.OTHER -> RemoteAction.PASS
    }
}
