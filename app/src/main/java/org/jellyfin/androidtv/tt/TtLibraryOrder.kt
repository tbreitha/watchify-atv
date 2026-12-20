package org.jellyfin.androidtv.tt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.api.client.extensions.userViewsApi
import java.util.UUID

/**
 * Tuner-Tags: Reihenfolge der Bibliotheken (Einstellungen → Personalisierung → Bibliotheken).
 * Gespeichert wird in der Benutzer-Konfiguration am Server (OrderedViews) – dieselbe Einstellung wie
 * „Startseite → Meine Medien“ im Web, gilt damit für Startseite, Web und alle Apps.
 */
object TtLibraryOrder {
	/** Zählt hoch, sobald die Reihenfolge gespeichert wurde – die Startseite baut ihre Zeilen dann neu auf. */
	private val _version = MutableStateFlow(0)
	val version: StateFlow<Int> = _version.asStateFlow()

	/** Startseite neu aufbauen lassen (z. B. nach Umschalten der Musik-Ansicht „Verzeichnisse“). */
	fun bump() { _version.value++ }

	/**
	 * [ordered] = angezeigte Bibliotheken in neuer Reihenfolge. Nicht angezeigte (z. B. Bücher/Ordner) kommen
	 * in ihrer bisherigen Reihenfolge dahinter.
	 */
	suspend fun save(api: ApiClient, ordered: List<UUID>): Boolean = withContext(Dispatchers.IO) {
		runCatching {
			val user by api.userApi.getCurrentUser()
			val config = user.configuration ?: return@runCatching false
			val all by api.userViewsApi.getUserViews(includeHidden = true)
			val rest = all.items.map { it.id }.filter { it !in ordered }
			api.userApi.updateUserConfiguration(user.id, config.copy(orderedViews = ordered + rest))
			_version.value++
			true
		}.getOrElse { false }
	}
}
