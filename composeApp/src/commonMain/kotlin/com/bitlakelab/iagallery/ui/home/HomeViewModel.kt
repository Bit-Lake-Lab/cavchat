package com.bitlakelab.iagallery.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitlakelab.iagallery.catalog.CatalogRepository
import com.bitlakelab.iagallery.engine.EngineManager
import com.bitlakelab.iagallery.tasks.GalleryTask
import com.bitlakelab.iagallery.tasks.Tasks
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class TaskTile(val task: GalleryTask, val models: Int)

data class HomeState(
    val tiles: List<TaskTile> = emptyList(),
    val engine: EngineManager.State? = null,
)

class HomeViewModel(catalog: CatalogRepository, engines: EngineManager) : ViewModel() {
    val state: StateFlow<HomeState> = combine(catalog.catalog, engines.state) { c, e ->
        HomeState(
            tiles = Tasks.all.map { t -> TaskTile(t, c.models.count { m -> t.modelTasks.any { m.supports(it) } }) },
            engine = e,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, HomeState())
}
