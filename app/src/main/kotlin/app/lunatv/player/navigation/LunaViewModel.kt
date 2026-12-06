package app.lunatv.player.navigation

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class LunaViewModel : ViewModel() {
    private val _navigation = MutableStateFlow(Navigation())
    val navigation: StateFlow<Navigation> = _navigation.asStateFlow()
    fun select(section: Section) { _navigation.value = _navigation.value.select(section) }
    fun addSource() { _navigation.value = _navigation.value.addSource() }
    fun choose(kind: SourceKind) { _navigation.value = _navigation.value.choose(kind) }
    fun manageSources() { _navigation.value = Navigation(Section.SETTINGS) }
    fun editSource(kind: SourceKind) { _navigation.value = Navigation(Section.SETTINGS).addSource().choose(kind) }
    fun back() { _navigation.value.back()?.let { _navigation.value = it } }
}
