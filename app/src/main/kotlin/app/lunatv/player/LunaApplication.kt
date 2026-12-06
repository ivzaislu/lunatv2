package app.lunatv.player

import android.app.Application
import androidx.room.Room
import app.lunatv.player.data.*
import app.lunatv.player.data.artwork.ArtworkLoader
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.catch

class LunaApplication : Application() {
    val graph: AppGraph by lazy { AppGraph(this) }
}
class AppGraph(app: Application) {
    private val database by lazy { Room.databaseBuilder(app, LunaDatabase::class.java, "luna.db").addMigrations(CredentialsMigration.fromV4()).fallbackToDestructiveMigrationFrom(1, 2, 3).build() }
    private val cipher by lazy { ConnectionCipher() }
    val sources by lazy { SourceRepository(database, cipher) }
    internal fun catalog(scope: kotlinx.coroutines.CoroutineScope) =
        M3uCatalogImporter(CatalogStore(database), cipher, scope)
    internal val catalogReader by lazy { CatalogReader(database) }
    internal val artwork by lazy { ArtworkLoader() }
    internal val library by lazy { LibraryRepository(database) }
    internal val historyScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    val settings by lazy { SettingsRepository(app) }
    init {
        historyScope.launch {
            settings.diagnosticsEnabled.catch { Diagnostics.enabled = false }.collect { Diagnostics.enabled = it }
        }
    }
}
