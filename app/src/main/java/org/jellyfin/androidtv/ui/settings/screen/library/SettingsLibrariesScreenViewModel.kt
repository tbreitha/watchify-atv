package org.jellyfin.androidtv.ui.settings.screen.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jellyfin.androidtv.data.repository.UserViewsRepository
import org.jellyfin.androidtv.tt.TtLibraryOrder
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.CollectionType
import java.util.UUID

class SettingsLibrariesScreenViewModel(
	private val userViewsRepository: UserViewsRepository,
	private val api: ApiClient,
) : ViewModel() {
	// Tuner-Tags: eigene Liste, damit sich die Reihenfolge verschieben lässt (gespeichert über TtLibraryOrder)
	private val _userViews = MutableStateFlow<List<BaseItemDto>>(emptyList())
	val userViews: StateFlow<List<BaseItemDto>> = _userViews.asStateFlow()
	private var savedOrder: List<UUID> = emptyList()

	// Tuner-Tags: Musikbibliotheken mit Startseiten-Ansicht „Verzeichnisse“ (gleiche Einstellung wie im Web)
	private val _folderLibraries = MutableStateFlow<Set<UUID>>(emptySet())
	val folderLibraries: StateFlow<Set<UUID>> = _folderLibraries.asStateFlow()

	init {
		viewModelScope.launch {
			runCatching { userViewsRepository.views.first().toList() }.getOrNull()?.let {
				_userViews.value = it
				savedOrder = it.map { view -> view.id }
				_folderLibraries.value = org.jellyfin.androidtv.tt.TtMusicFolders.enabledLibraries(api, it)
			}
		}
	}

	fun toggleFolders(id: UUID, onResult: (Boolean) -> Unit) {
		val on = id !in _folderLibraries.value
		viewModelScope.launch {
			val ok = org.jellyfin.androidtv.tt.TtMusicFolders.setEnabled(api, id, on)
			if (ok) {
				_folderLibraries.value = if (on) _folderLibraries.value + id else _folderLibraries.value - id
				// Startseite neu aufbauen
				TtLibraryOrder.bump()
			}
			onResult(ok)
		}
	}

	fun allowGridView(collectionType: CollectionType?) = userViewsRepository.allowGridView(collectionType)

	/** Bibliothek [id] um [step] Plätze verschieben (nur lokal, gespeichert wird mit [saveOrder]). */
	fun move(id: UUID, step: Int) {
		val list = _userViews.value.toMutableList()
		val i = list.indexOfFirst { it.id == id }
		val j = i + step
		if (i < 0 || j !in list.indices) return
		list.add(j, list.removeAt(i))
		_userViews.value = list
	}

	/** Reihenfolge am Server speichern, falls geändert. null = nichts geändert, sonst Erfolg. */
	fun saveOrder(onResult: (Boolean?) -> Unit) {
		val order = _userViews.value.map { it.id }
		if (order == savedOrder) return onResult(null)
		viewModelScope.launch {
			val ok = TtLibraryOrder.save(api, order)
			if (ok) savedOrder = order
			onResult(ok)
		}
	}
}
