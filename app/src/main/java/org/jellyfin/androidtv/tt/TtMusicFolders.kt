package org.jellyfin.androidtv.tt

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import androidx.fragment.compose.content
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.Row as LeanbackRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.data.repository.ItemRepository
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.composable.AsyncImage
import org.jellyfin.androidtv.ui.home.HomeFragmentRow
import org.jellyfin.androidtv.ui.itemhandling.BaseItemDtoBaseRowItem
import org.jellyfin.androidtv.ui.navigation.Destinations
import org.jellyfin.androidtv.ui.navigation.NavigationRepository
import org.jellyfin.androidtv.ui.playback.MediaManager
import org.jellyfin.androidtv.ui.presentation.CardPresenter
import org.jellyfin.androidtv.ui.presentation.MutableObjectAdapter
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbar
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbarActiveButton
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.displayPreferencesApi
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemSortBy
import org.koin.compose.koinInject
import org.koin.java.KoinJavaComponent
import timber.log.Timber
import java.util.UUID

/**
 * Tuner-Tags: Musik so zeigen, wie sie auf dem NAS liegt (Ordner → Unterordner → Lieder).
 *
 * Schalter = dieselbe Benutzereinstellung wie in der Weboberfläche (Einstellungen → Startseite → Musik → „Verzeichnisse“,
 * userSettings „landing-<Bibliothek>“ = "folders" in den DisplayPreferences „usersettings“/„emby“). Ist sie gesetzt,
 * zeigt die Startseite statt „Kürzlich hinzugefügt in Musik“ eine Zeile mit den Ordnern der Bibliothek.
 */
object TtMusicFolders {
	private const val PREFS_ID = "usersettings"
	private const val PREFS_CLIENT = "emby"
	private const val FOLDERS = "folders"

	private fun key(library: UUID) = "landing-" + library.toString().replace("-", "")

	/** Musikbibliotheken aus [views], bei denen „Verzeichnisse“ eingestellt ist. */
	suspend fun enabledLibraries(api: ApiClient, views: Collection<BaseItemDto>): Set<UUID> = withContext(Dispatchers.IO) {
		val music = views.filter { it.collectionType == CollectionType.MUSIC }
		if (music.isEmpty()) return@withContext emptySet()
		val prefs = runCatching {
			api.displayPreferencesApi.getDisplayPreferences(displayPreferencesId = PREFS_ID, client = PREFS_CLIENT).content.customPrefs
		}.getOrElse { Timber.w(it, "usersettings nicht lesbar"); emptyMap() }
		music.filter { prefs[key(it.id)] == FOLDERS }.map { it.id }.toSet()
	}

	suspend fun isEnabled(api: ApiClient, library: UUID): Boolean = withContext(Dispatchers.IO) {
		runCatching {
			api.displayPreferencesApi.getDisplayPreferences(displayPreferencesId = PREFS_ID, client = PREFS_CLIENT).content.customPrefs[key(library)] == FOLDERS
		}.getOrDefault(false)
	}

	/** Schalter setzen (an = „Verzeichnisse“, aus = Standardansicht). */
	suspend fun setEnabled(api: ApiClient, library: UUID, on: Boolean): Boolean = withContext(Dispatchers.IO) {
		runCatching {
			val dto = api.displayPreferencesApi.getDisplayPreferences(displayPreferencesId = PREFS_ID, client = PREFS_CLIENT).content
			val prefs = dto.customPrefs.toMutableMap()
			if (on) prefs[key(library)] = FOLDERS else prefs.remove(key(library))
			api.displayPreferencesApi.updateDisplayPreferences(displayPreferencesId = PREFS_ID, client = PREFS_CLIENT, data = dto.copy(customPrefs = prefs))
			true
		}.getOrElse { Timber.w(it, "usersettings nicht speicherbar"); false }
	}

	/** Inhalt eines Ordners: Unterordner zuerst, dann Dateien, jeweils nach Name. */
	suspend fun children(api: ApiClient, parent: UUID): List<BaseItemDto> = withContext(Dispatchers.IO) {
		val items = api.itemsApi.getItems(
			parentId = parent,
			recursive = false,
			sortBy = setOf(ItemSortBy.IS_FOLDER, ItemSortBy.SORT_NAME),
			fields = ItemRepository.browseFields,
			imageTypeLimit = 1,
			limit = 2000,
		).content.items
		items.filter { it.isFolder == true } + items.filter { it.isFolder != true }
	}

	/** Alle Lieder unterhalb eines Ordners (für „Alle abspielen“/„Zufällig“). */
	suspend fun allTracks(api: ApiClient, parent: UUID): List<BaseItemDto> = withContext(Dispatchers.IO) {
		api.itemsApi.getItems(
			parentId = parent,
			recursive = true,
			includeItemTypes = setOf(BaseItemKind.AUDIO),
			sortBy = setOf(ItemSortBy.ALBUM, ItemSortBy.PARENT_INDEX_NUMBER, ItemSortBy.INDEX_NUMBER, ItemSortBy.SORT_NAME),
			fields = ItemRepository.browseFields,
			limit = 1000,
		).content.items
	}

	/** Künstler-/Albumordner als Ordner anzeigen (Symbol + Klick öffnen den Ordner statt der Künstler-/Albumseite). */
	fun asFolder(item: BaseItemDto): BaseItemDto =
		if (item.isFolder == true && item.type in setOf(BaseItemKind.MUSIC_ARTIST, BaseItemKind.MUSIC_ALBUM)) item.copy(type = BaseItemKind.FOLDER) else item
}

/** Kachel einer Ordnerzeile auf der Startseite – ItemLauncher öffnet damit den Ordner-Bildschirm. */
class TtNasFolderRowItem(item: BaseItemDto) : BaseItemDtoBaseRowItem(TtMusicFolders.asFolder(item))

/** Startseiten-Zeile „<Bibliothek>“ mit den Ordnern der Musikbibliothek. */
class HomeFragmentNasFoldersRow(private val library: BaseItemDto) : HomeFragmentRow {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

	override fun addToRowsAdapter(context: Context, cardPresenter: CardPresenter, rowsAdapter: MutableObjectAdapter<LeanbackRow>) {
		val adapter = MutableObjectAdapter<Any>(cardPresenter)
		rowsAdapter.add(ListRow(HeaderItem(library.name.orEmpty()), adapter))
		val api = KoinJavaComponent.get<ApiClient>(ApiClient::class.java)
		scope.launch {
			runCatching { TtMusicFolders.children(api, library.id) }
				.onSuccess { list -> list.forEach { adapter.add(TtNasFolderRowItem(it)) } }
				.onFailure { Timber.w(it, "Musikordner nicht ladbar") }
		}
	}
}

class MusicFoldersFragment : Fragment() {
	companion object {
		const val ARG_ID = "FolderId"
		const val ARG_NAME = "FolderName"
	}

	override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?) = content {
		val id = remember { requireArguments().getString(ARG_ID)?.let(UUID::fromString) }
		val name = remember { requireArguments().getString(ARG_NAME).orEmpty() }
		Column(Modifier.fillMaxSize()) {
			MainToolbar(MainToolbarActiveButton.None)
			if (id != null) MusicFolderScreen(id, name)
		}
	}
}

private sealed interface Eintrag {
	data class Knopf(val text: String, val shuffle: Boolean) : Eintrag
	data class Element(val item: BaseItemDto) : Eintrag
}

@Composable
private fun MusicFolderScreen(folderId: UUID, name: String) {
	val api = koinInject<ApiClient>()
	val mediaManager = koinInject<MediaManager>()
	val navigation = koinInject<NavigationRepository>()
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	var items by remember { mutableStateOf<List<BaseItemDto>?>(null) }
	var fehler by remember { mutableStateOf(false) }
	LaunchedEffect(folderId) {
		runCatching { TtMusicFolders.children(api, folderId) }.onSuccess { items = it }.onFailure { fehler = true }
	}
	val tracks = items.orEmpty().filter { it.type == BaseItemKind.AUDIO }
	val eintraege = buildList<Eintrag> {
		if (!items.isNullOrEmpty()) {
			add(Eintrag.Knopf(context.getString(R.string.tt_folders_play_all), false))
			add(Eintrag.Knopf(context.getString(R.string.tt_folders_shuffle), true))
		}
		items.orEmpty().forEach { add(Eintrag.Element(it)) }
	}
	val first = remember { FocusRequester() }
	val state = rememberLazyListState()

	fun playAll(shuffle: Boolean) = scope.launch {
		val list = runCatching { TtMusicFolders.allTracks(api, folderId) }.getOrDefault(emptyList())
		if (list.isEmpty()) Toast.makeText(context, R.string.tt_folders_empty, Toast.LENGTH_SHORT).show()
		else mediaManager.playNow(context, list, 0, shuffle)
	}

	Column(Modifier.fillMaxSize().padding(horizontal = 48.dp)) {
		Text(name, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
		Text(
			when {
				fehler -> context.getString(R.string.tt_folders_error)
				items == null -> context.getString(R.string.loading)
				else -> context.getString(R.string.tt_folders_count, items!!.count { it.isFolder == true }, tracks.size)
			},
			color = Grau, fontSize = 15.sp,
		)
		Spacer(Modifier.height(12.dp))
		LazyColumn(state = state, contentPadding = PaddingValues(bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
			itemsIndexed(eintraege, key = { i, e -> if (e is Eintrag.Element) e.item.id.toString() else "k$i" }) { index, e ->
				var focused by remember { mutableStateOf(false) }
				val onOk: () -> Unit = when (e) {
					is Eintrag.Knopf -> ({ playAll(e.shuffle) })
					is Eintrag.Element -> ({
						val item = e.item
						if (item.isFolder == true) navigation.navigate(Destinations.ttMusicFolder(item.id, item.name.orEmpty()))
						else if (item.type == BaseItemKind.AUDIO) mediaManager.playNow(context, tracks, tracks.indexOf(item).coerceAtLeast(0), false)
						else Toast.makeText(context, R.string.tt_folders_not_playable, Toast.LENGTH_SHORT).show()
					})
				}
				Row(
					Modifier
						.fillMaxWidth()
						.then(if (index == 0) Modifier.focusRequester(first) else Modifier)
						.onFocusChanged { focused = it.isFocused }
						.onKeyEvent { k -> if (k.type == KeyEventType.KeyUp && isOk(k.nativeKeyEvent.keyCode)) { onOk(); true } else false }
						.focusable()
						.background(if (focused) Color(0xFF374151) else Color(0x22FFFFFF), RoundedCornerShape(10.dp))
						.then(if (focused) Modifier.border(2.dp, Akzent, RoundedCornerShape(10.dp)) else Modifier)
						.padding(horizontal = 14.dp, vertical = 8.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					when (e) {
						is Eintrag.Knopf -> Text(if (e.shuffle) "⤮  ${e.text}" else "▶  ${e.text}", color = Color.White, fontSize = 18.sp)
						is Eintrag.Element -> FolderEntry(api, e.item)
					}
				}
			}
		}
	}
	LaunchedEffect(eintraege.isNotEmpty()) { if (eintraege.isNotEmpty()) runCatching { first.requestFocus() } }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.FolderEntry(api: ApiClient, item: BaseItemDto) {
	val ordner = item.isFolder == true
	Box(Modifier.size(52.dp).background(Color(0xFF1F2937), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
		val tag = item.imageTags?.get(ImageType.PRIMARY)
		val albumTag = item.albumPrimaryImageTag
		when {
			tag != null -> AsyncImage(url = api.imageApi.getItemImageUrl(itemId = item.id, imageType = ImageType.PRIMARY, tag = tag, maxHeight = 104), modifier = Modifier.fillMaxSize())
			!ordner && albumTag != null && item.albumId != null ->
				AsyncImage(url = api.imageApi.getItemImageUrl(itemId = item.albumId!!, imageType = ImageType.PRIMARY, tag = albumTag, maxHeight = 104), modifier = Modifier.fillMaxSize())
			else -> Text(if (ordner) "📁" else "♪", color = Hell, fontSize = 24.sp)
		}
	}
	Spacer(Modifier.width(14.dp))
	Column(Modifier.weight(1f)) {
		Text(item.name.orEmpty(), color = Color.White, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
		val info = if (ordner) item.childCount?.let { "$it" } else listOfNotNull(
			item.artists?.joinToString(", ")?.takeIf { it.isNotBlank() },
			item.runTimeTicks?.let { t -> val s = t / 10_000_000; "%d:%02d".format(s / 60, s % 60) },
		).joinToString("  ·  ").takeIf { it.isNotBlank() }
		if (info != null) Text(info, color = Grau, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
	}
	if (ordner) Text("›", color = Grau, fontSize = 26.sp)
}

