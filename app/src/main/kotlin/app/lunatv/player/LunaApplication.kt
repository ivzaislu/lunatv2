package app.lunatv.player

import android.app.Application
import androidx.room.Room
import app.lunatv.player.data.*

class LunaApplication : Application() {
    val graph: AppGraph by lazy { AppGraph(this) }
}
class AppGraph(app: Application) {
    private val database by lazy { Room.databaseBuilder(app, LunaDatabase::class.java, "luna.db").build() }
    val sources by lazy { SourceRepository(database, ConnectionCipher()) }
    val settings by lazy { SettingsRepository(app) }
}
