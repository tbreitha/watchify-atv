package org.jellyfin.androidtv.tt

import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.Fragment
import androidx.fragment.compose.content
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.ScreensaverLock
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.base.button.Button
import org.jellyfin.androidtv.ui.composable.AsyncImage
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbar
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbarActiveButton
import java.time.Instant

/** Pluto-Gelb (Hintergrund des Original-Logos). */
val PlutoGelb = Color(0xFFFFF200)

/** Farbverläufe der Kategoriekacheln (wie in der Android-Auto-App, reihum). */
internal val KategorieFarben = listOf(
	Color(0xFF2DD4BF) to Color(0xFF047857),
	Color(0xFFF97316) to Color(0xFFC2410C),
	Color(0xFFA855F7) to Color(0xFF6D28D9),
	Color(0xFF38BDF8) to Color(0xFF1D4ED8),
	Color(0xFFF43F5E) to Color(0xFFBE123C),
	Color(0xFFFACC15) to Color(0xFFCA8A04),
	Color(0xFF84CC16) to Color(0xFF3F6212),
	Color(0xFFEC4899) to Color(0xFF9D174D),
)

/** Gerade gespielter Sender: Kategorie (zum Umschalten) und Sender-ID. */
/** Zweimal OK innerhalb dieser Zeit = zum letzten Sender. */
private const val DOUBLE_OK_MS = 400L

private data class PlutoPlaying(val category: String, val channelId: String)

/**
 * Tuner-Tags: Pluto TV – Kategorien links, Sender der Kategorie rechts (Logo, Name, laufende Sendung + Restzeit);
 * OK spielt den Sender im Vollbild. Im Player schalten ▲▼ bzw. Kanal +/- innerhalb der Kategorie, OK blendet die
 * Infos ein, Zurück führt zur Liste. Läuft komplett ohne Jellyfin-Server (Streams direkt von Pluto).
 */
abstract class FastFragment(
	private val provider: TtFastProvider,
	private val button: MainToolbarActiveButton,
) : Fragment() {
	override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?) = content {
		PlutoScreen(provider, toolbar = { MainToolbar(button) })
	}
}

class PlutoFragment : FastFragment(TtPluto, MainToolbarActiveButton.Pluto)

/** Tuner-Tags: Samsung TV Plus – gleicher Bildschirm wie Pluto TV. */
class SamsungFragment : FastFragment(TtSamsungTv, MainToolbarActiveButton.Samsung)

/** Tuner-Tags: Rakuten TV – gleicher Bildschirm wie Pluto TV. */
class RakutenFragment : FastFragment(TtRakutenTv, MainToolbarActiveButton.Rakuten)

/** Tuner-Tags: Favoriten und zuletzt gesehene Sender aller Angebote. */
class FavoritesFragment : FastFragment(TtFavoritesTv, MainToolbarActiveButton.Favorites)

/**
 * Senderbildschirm eines Angebots. [toolbar] ist die obere Leiste (mit Jellyfin: Hauptleiste; ohne Server: eigene
 * Leiste); [onManage] zeigt unter den Kategorien einen Eintrag „Listen verwalten“ (eigene M3U-Listen).
 */
@Composable
internal fun PlutoScreen(provider: TtFastProvider, toolbar: @Composable () -> Unit, onManage: (() -> Unit)? = null) {
	val appContext = LocalContext.current
	remember { TtFavorites.init(appContext) }
	val favorites by TtFavorites.favorites.collectAsState()
	var channels by remember { mutableStateOf(TtListenSpeicher.angebote[provider]) }
	var failed by remember { mutableStateOf(false) }
	var loadTick by remember { mutableIntStateOf(0) }
	var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
	var playing by remember { mutableStateOf<PlutoPlaying?>(null) }
	// zuletzt gesehener Sender (zweimal OK im Player springt hin und her) und der zuletzt beendete
	var previous by remember { mutableStateOf<PlutoPlaying?>(null) }
	var lastClosed by remember { mutableStateOf<PlutoPlaying?>(null) }
	fun play(next: PlutoPlaying) {
		val before = playing ?: lastClosed
		if (before != null && before.channelId != next.channelId) previous = before
		playing = next
		TtFavorites.played(provider, next.channelId)
	}
	var selectedCategory by remember { mutableIntStateOf(0) }
	// Sender, auf den nach dem Verlassen des Players der Fokus zurückgeht
	var returnTo by remember { mutableStateOf<String?>(null) }
	// zuletzt gespielten Sender dieses Angebots (auch nach Neustart) einmal vormarkieren, sobald Sender da sind
	var premarked by remember { mutableStateOf(false) }
	fun premark(list: List<PlutoChannel>) {
		if (premarked) return
		premarked = true
		if (provider === TtFavoritesTv) return
		TtFavorites.lastPlayed(provider)?.let { id -> list.firstOrNull { it.id == id } }?.let { last ->
			list.map { it.category }.distinct().indexOf(last.category).takeIf { it >= 0 }?.let { selectedCategory = it }
			returnTo = last.id
		}
	}
	remember { channels?.let { premark(it) } }
	// Zurück wurde gerade verarbeitet: Loslassen bzw. doppelt gelieferte Taste (Android 16) nicht als zweites Zurück werten
	var backHandledAt by remember { mutableLongStateOf(0L) }
	var backGuard by remember { mutableStateOf(false) }
	val scope = rememberCoroutineScope()

	// Senderliste + Programm laden; danach alle 2 Stunden nachladen (das Programm reicht 3 Stunden) – auch während
	// ein Pluto-Sender läuft, damit Infoeinblendung und Liste aktuell bleiben
	// Favoriten-Bildschirm: nach dem Hinzufügen/Entfernen eines Favoriten neu zusammenstellen
	LaunchedEffect(loadTick, if (provider === TtFavoritesTv) favorites else Unit) {
		while (true) {
			runCatching { provider.load() }
				.onSuccess { list ->
					premark(list)
					channels = list; failed = false; TtFavorites.remember(provider, list)
					TtListenSpeicher.angebote[provider] = list
				}
				.onFailure { if (channels == null) failed = true }
			delay(provider.reloadMs)
		}
	}
	// Uhr für laufende Sendung / Restzeit
	LaunchedEffect(Unit) {
		while (true) {
			delay(30_000)
			now = System.currentTimeMillis()
		}
	}

	val categories = remember(channels) {
		channels.orEmpty().groupBy { it.category }.map { (name, list) -> name to list }
	}

	fun closePlayer() {
		backHandledAt = SystemClock.uptimeMillis()
		backGuard = true
		returnTo = playing?.channelId
		lastClosed = playing
		playing?.let { p -> categories.indexOfFirst { it.first == p.category }.takeIf { it >= 0 }?.let { selectedCategory = it } }
		playing = null
		now = System.currentTimeMillis()
		scope.launch { delay(700); backGuard = false }
	}

	BackHandler(enabled = playing != null || backGuard) { if (playing != null) closePlayer() }

	// Umschalt-Timer: in diesem Bildschirm umschalten (nur solange er sichtbar ist); vorgemerkten Sender beim Laden spielen
	val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
	fun playTimer(source: String, channelId: String): Boolean {
		val key = if (provider === TtFavoritesTv) "$source|$channelId"
		else if (TtFavorites.sources[source] === provider) channelId else return false
		val ch = channels?.firstOrNull { it.id == key } ?: return false
		play(PlutoPlaying(ch.category, ch.id))
		return true
	}
	DisposableEffect(provider) {
		val handler: (String, String) -> Boolean = { source, id ->
			lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) && playTimer(source, id)
		}
		TtReminders.fastSwitchHandler = handler
		onDispose { if (TtReminders.fastSwitchHandler === handler) TtReminders.fastSwitchHandler = null }
	}
	LaunchedEffect(channels) {
		if (channels == null) return@LaunchedEffect
		val source = TtFavorites.sources.entries.firstOrNull { it.value === provider }?.key ?: return@LaunchedEffect
		TtReminders.takePending(source)?.let { playTimer(source, it) }
	}

	Box(
		Modifier
			.fillMaxSize()
			.onPreviewKeyEvent { e ->
				val code = e.nativeKeyEvent.keyCode
				// Loslassen von Zurück nach dem Schließen des Players schlucken (sonst verlässt es auch die Liste)
				(code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_BUTTON_B) &&
					playing == null && SystemClock.uptimeMillis() - backHandledAt < 700
			}
	) {
		val p = playing
		if (p == null) {
			Column(Modifier.fillMaxSize()) {
				toolbar()
				val list = channels
				when {
					list == null && failed -> Column(
						Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
					) {
						Text(stringResource(R.string.tt_fast_error, provider.title), color = Color.White, fontSize = 20.sp)
						Spacer(Modifier.height(16.dp))
						val retry = remember { FocusRequester() }
						Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
							Button(onClick = { failed = false; loadTick++ }, modifier = Modifier.focusRequester(retry)) {
								Text(stringResource(R.string.tt_pluto_retry))
							}
							// eigene TV-Listen: falsche/unerreichbare Adresse muss sich hier korrigieren lassen
							if (onManage != null) Button(onClick = onManage) { Text(stringResource(R.string.tt_m3u_manage)) }
						}
						LaunchedEffect(Unit) { runCatching { retry.requestFocus() } }
					}
					list == null -> Column(
						Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
					) {
						Text(stringResource(R.string.tt_fast_loading, provider.title), color = Grau, fontSize = 20.sp)
						// Laden kann bei nicht erreichbarer Adresse lange dauern – Verwaltung schon jetzt erreichbar
						if (onManage != null) {
							Spacer(Modifier.height(16.dp))
							val manage = remember { FocusRequester() }
							Button(onClick = onManage, modifier = Modifier.focusRequester(manage)) { Text(stringResource(R.string.tt_m3u_manage)) }
							LaunchedEffect(Unit) { runCatching { manage.requestFocus() } }
						}
					}
					list.isEmpty() && provider === TtFavoritesTv -> Box(Modifier.fillMaxSize().padding(48.dp), contentAlignment = Alignment.Center) {
						Text(stringResource(R.string.tt_fav_empty), color = Grau, fontSize = 20.sp)
					}
					else -> PlutoBrowser(
						provider = provider,
						favorites = favorites,
						categories = categories,
						now = now,
						selectedCategory = selectedCategory.coerceIn(0, (categories.size - 1).coerceAtLeast(0)),
						onSelectCategory = { selectedCategory = it },
						returnTo = returnTo,
						onReturned = { returnTo = null },
						onPlay = { category, channel -> play(PlutoPlaying(category, channel.id)) },
						onManage = onManage,
						// nur eine eigene TV-Liste: Fokus gleich auf die Sender
						directToChannels = provider === TtM3uTv && TtM3uTv.lists.value.size == 1,
					)
				}
			}
		} else {
			val inCategory = categories.firstOrNull { it.first == p.category }?.second.orEmpty()
			// Favoriten: Senderleiste und ▲/▼ zeigen die ganze Liste, aus der der laufende Sender stammt
			var sourceList by remember { mutableStateOf<List<PlutoChannel>?>(null) }
			LaunchedEffect(p.channelId) {
				if (provider !== TtFavoritesTv || sourceList?.any { it.id == p.channelId } == true) return@LaunchedEffect
				sourceList = runCatching { TtFavoritesTv.sourceListOf(p.channelId) }.getOrNull()?.takeIf { l -> l.any { it.id == p.channelId } }
			}
			PlutoPlayer(
				provider = provider,
				channels = sourceList?.takeIf { l -> l.any { it.id == p.channelId } } ?: inCategory,
				channelId = p.channelId,
				onSwitch = { id -> play(p.copy(channelId = id)) },
				onPrevious = { previous?.takeIf { prev -> categories.any { it.first == prev.category } }?.let { play(it) } },
				onExit = { closePlayer() },
			)
		}
	}
}

/** Element einer Lazy-Liste fokussieren (vorher hinscrollen, bis es komponiert ist). */
private suspend fun focusItem(state: LazyListState, requesters: List<FocusRequester>, index: Int) {
	if (index !in requesters.indices) return
	if (state.layoutInfo.visibleItemsInfo.none { it.index == index }) state.scrollToItem((index - 2).coerceAtLeast(0))
	repeat(10) {
		withFrameNanos { }
		val r = runCatching { requesters[index].requestFocus() }
		if (r.isSuccess && r.getOrNull() != false) return
	}
}

@Composable
private fun PlutoBrowser(
	provider: TtFastProvider,
	favorites: List<String>,
	categories: List<Pair<String, List<PlutoChannel>>>,
	now: Long,
	selectedCategory: Int,
	onSelectCategory: (Int) -> Unit,
	returnTo: String?,
	onReturned: () -> Unit,
	onPlay: (String, PlutoChannel) -> Unit,
	onManage: (() -> Unit)? = null,
	directToChannels: Boolean = false,
) {
	val scope = rememberCoroutineScope()
	val catState = rememberLazyListState()
	val chState = rememberLazyListState()
	val catRequesters = remember(categories.size) { List(categories.size) { FocusRequester() } }
	val channels = categories.getOrNull(selectedCategory)?.second.orEmpty()
	val chRequesters = remember(channels.size, selectedCategory) { List(channels.size) { FocusRequester() } }
	var focusedChannel by remember(selectedCategory) { mutableIntStateOf(0) }
	val context = LocalContext.current
	// OK wurde lang gedrückt (Favorit umgeschaltet) -> Loslassen spielt nicht ab
	var longOk by remember { mutableStateOf(false) }
	// OK wurde auf einem Sender gedrückt (Loslassen ohne Drücken, z. B. nach OK in der oberen Leiste, spielt nicht ab)
	var okDown by remember { mutableStateOf(false) }
	// ein Sender hat gerade den Fokus / Benutzer hat schon selbst eine Taste gedrückt (Anfangsfokus dann nicht mehr setzen)
	var channelFocused by remember { mutableStateOf(false) }
	var userMoved by remember { mutableStateOf(false) }

	// Anfangsfokus: zuletzt gespielte Gruppe + Sender (auch beim Öffnen über die obere Leiste und zurück aus dem Player),
	// bei nur einer eigenen Liste ohne gemerkten Sender gleich der erste Sender, sonst die gewählte Kategorie.
	// Mehrfach nachfassen: beim Aufbau kann kurz eine Kategorie bzw. die Leiste den Fokus bekommen und die Auswahl verstellen.
	val curCategory by rememberUpdatedState(selectedCategory)
	val curCategories by rememberUpdatedState(categories)
	val curChRequesters by rememberUpdatedState(chRequesters)
	LaunchedEffect(Unit) {
		val targetCat = selectedCategory
		val targetId = returnTo
		if (targetId == null && !directToChannels) {
			focusItem(catState, catRequesters, targetCat)
			return@LaunchedEffect
		}
		val started = SystemClock.uptimeMillis()
		while (!userMoved && SystemClock.uptimeMillis() - started < 1500) {
			if (curCategory != targetCat) onSelectCategory(targetCat)
			withFrameNanos { }
			withFrameNanos { }
			val list = curCategories.getOrNull(targetCat)?.second.orEmpty()
			if (list.isEmpty()) break
			val idx = targetId?.let { id -> list.indexOfFirst { it.id == id } }?.takeIf { it >= 0 } ?: 0
			if (!(channelFocused && focusedChannel == idx && curCategory == targetCat)) {
				focusedChannel = idx
				focusItem(chState, curChRequesters, idx)
			}
			delay(150)
		}
		onReturned()
	}

	Column(
		Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, bottom = 16.dp)
			.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown) userMoved = true; false },
	) {
		Row(Modifier.weight(1f)) {
			// Kategorien
			LazyColumn(
				state = catState,
				modifier = Modifier.width(330.dp).fillMaxHeight(),
				contentPadding = PaddingValues(vertical = 8.dp),
				verticalArrangement = Arrangement.spacedBy(6.dp),
			) {
				itemsIndexed(categories, key = { _, c -> c.first }) { index, (name, list) ->
					var focused by remember { mutableStateOf(false) }
					val (c1, c2) = KategorieFarben[index % KategorieFarben.size]
					Row(
						Modifier
							.fillMaxWidth()
							.focusRequester(catRequesters[index])
							.onFocusChanged { focused = it.isFocused; if (it.isFocused) { channelFocused = false; onSelectCategory(index) } }
							.onPreviewKeyEvent { e ->
								if (e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || isOk(e.nativeKeyEvent.keyCode)) {
									if (e.type == KeyEventType.KeyDown) scope.launch {
										focusItem(chState, chRequesters, focusedChannel.coerceIn(0, (channels.size - 1).coerceAtLeast(0)))
									}
									true
								} else false
							}
							.background(
								when {
									focused -> Color(0xFF374151)
									index == selectedCategory -> Color(0xFF1F2937)
									else -> Color.Transparent
								},
								RoundedCornerShape(10.dp),
							)
							.border(if (focused) 2.dp else 0.dp, if (focused) Akzent else Color.Transparent, RoundedCornerShape(10.dp))
							.focusable()
							.padding(horizontal = 10.dp, vertical = 8.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Box(
							Modifier.size(44.dp).background(Brush.linearGradient(listOf(c1, c2)), RoundedCornerShape(10.dp)),
							contentAlignment = Alignment.Center,
						) {
							Image(
								painterResource(TtPluto.categoryIcon(name)), null,
								modifier = Modifier.size(28.dp), colorFilter = ColorFilter.tint(Color.White),
							)
						}
						Spacer(Modifier.width(12.dp))
						Column(Modifier.weight(1f)) {
							Text(name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
							Text(stringResource(R.string.tt_pluto_channel_count, list.size), color = Grau, fontSize = 13.sp)
						}
					}
				}
				// eigene Listen: Verwalten als letzter Eintrag der Kategorien
				if (onManage != null) item(key = "_manage") {
					var focused by remember { mutableStateOf(false) }
					Row(
						Modifier
							.fillMaxWidth()
							.onFocusChanged { focused = it.isFocused }
							.onPreviewKeyEvent { e ->
								if (isOk(e.nativeKeyEvent.keyCode)) { if (e.type == KeyEventType.KeyUp) onManage(); true } else false
							}
							.background(if (focused) Color(0xFF374151) else Color.Transparent, RoundedCornerShape(10.dp))
							.border(if (focused) 2.dp else 0.dp, if (focused) Akzent else Color.Transparent, RoundedCornerShape(10.dp))
							.focusable()
							.padding(horizontal = 10.dp, vertical = 12.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Text("⚙", color = Color.White, fontSize = 22.sp, modifier = Modifier.width(44.dp))
						Spacer(Modifier.width(12.dp))
						Text(stringResource(R.string.tt_m3u_manage), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
					}
				}
			}

			Spacer(Modifier.width(24.dp))

			// Sender der Kategorie
			LazyColumn(
				state = chState,
				modifier = Modifier.weight(1f).fillMaxHeight(),
				contentPadding = PaddingValues(vertical = 8.dp),
				verticalArrangement = Arrangement.spacedBy(6.dp),
			) {
				itemsIndexed(channels, key = { _, c -> c.id }) { index, channel ->
					var focused by remember { mutableStateOf(false) }
					Row(
						Modifier
							.fillMaxWidth()
							.focusRequester(chRequesters.getOrElse(index) { FocusRequester() })
							.onFocusChanged { focused = it.isFocused; if (it.isFocused) { focusedChannel = index; channelFocused = true } }
							.onPreviewKeyEvent { e ->
								val code = e.nativeKeyEvent.keyCode
								when {
									code == KeyEvent.KEYCODE_DPAD_LEFT -> {
										if (e.type == KeyEventType.KeyDown) scope.launch { focusItem(catState, catRequesters, selectedCategory) }
										true
									}
									isOk(code) -> {
										when {
											e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 1 -> {
												longOk = true
												toggleFavorite(context, provider, channel.id)
											}
											e.type == KeyEventType.KeyDown -> okDown = true
											e.type == KeyEventType.KeyUp && longOk -> { longOk = false; okDown = false }
											// nur abspielen, wenn OK auch hier gedrückt wurde (nicht nur losgelassen nach OK in der Leiste)
											e.type == KeyEventType.KeyUp && okDown -> { okDown = false; categories.getOrNull(selectedCategory)?.let { onPlay(it.first, channel) } }
										}
										true
									}
									code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_BOOKMARK -> {
										if (e.type == KeyEventType.KeyUp) toggleFavorite(context, provider, channel.id)
										true
									}
									// Kanal +/− bzw. Bild auf/ab: seitenweise blättern
									pageStep(code) != null -> {
										if (e.type == KeyEventType.KeyDown && channels.isNotEmpty()) {
											val page = (chState.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)
											val target = (index + pageStep(code)!! * page).coerceIn(0, channels.lastIndex)
											scope.launch { chState.scrollToItem((target - 2).coerceAtLeast(0)); focusItem(chState, chRequesters, target) }
										}
										true
									}
									else -> false
								}
							}
							.background(if (focused) Color(0xFF374151) else Color(0xFF111827), RoundedCornerShape(10.dp))
							.border(if (focused) 2.dp else 0.dp, if (focused) Akzent else Color.Transparent, RoundedCornerShape(10.dp))
							.focusable()
							.padding(10.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						ChannelRow(channel, now, TtFavorites.keyOf(provider, channel.id) in favorites)
					}
				}
			}
		}
		Text(stringResource(R.string.tt_pluto_list_hint), color = Grau, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
	}
}

/** Favorit an/aus mit kurzer Meldung. */
private fun toggleFavorite(context: android.content.Context, provider: TtFastProvider, channelId: String) {
	val added = TtFavorites.toggle(provider, channelId)
	android.widget.Toast.makeText(context, if (added) R.string.tt_fav_added else R.string.tt_fav_removed, android.widget.Toast.LENGTH_SHORT).show()
}

@Composable
private fun ChannelLogo(channel: PlutoChannel, width: Int) {
	Box(
		Modifier.width(width.dp).height((width * 9 / 16).dp).background(Color(0xFF1F2937), RoundedCornerShape(8.dp)).padding(6.dp),
		contentAlignment = Alignment.Center,
	) {
		if (channel.logo != null) AsyncImage(modifier = Modifier.fillMaxSize(), url = channel.logo, aspectRatio = 16f / 9f)
		else Text(channel.name.take(2), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
	}
}

/** Restzeit der Sendung „noch 37 Min.“ bzw. „noch 1:05 Std.“. */
@Composable
private fun remaining(p: PlutoProgramme, now: Long): String = restzeit((p.stop - now + 59_999) / 60_000)

private fun time(ms: Long) = uhr.format(Instant.ofEpochMilli(ms))

@Composable
private fun RowScope.ChannelRow(channel: PlutoChannel, now: Long, favorite: Boolean = false) {
	val (current, next) = channel.nowNext(now)
	ChannelLogo(channel, 112)
	Spacer(Modifier.width(14.dp))
	Column(Modifier.weight(1f)) {
		Text(
			(if (favorite) "★ " else "") + (if (channel.number > 0) "${channel.number}  ${channel.name}" else channel.name),
			color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
		)
		if (current != null) {
			Text(
				"${time(current.start)}–${time(current.stop)}  ${current.title} · ${remaining(current, now)}",
				color = Color(0xFFE5E7EB), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
			)
			Fortschritt(anteil(current.start, current.stop, now), Modifier.padding(top = 4.dp).width(260.dp), hoehe = 4.dp, spur = SpurDunkel)
		} else {
			Text(stringResource(R.string.tt_pluto_no_programme), color = Grau, fontSize = 15.sp)
		}
		if (next != null) Text(
			stringResource(R.string.tt_pluto_next, time(next.start), next.title),
			color = Grau, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
		)
	}
}


@OptIn(UnstableApi::class)
@Composable
private fun PlutoPlayer(
	provider: TtFastProvider,
	channels: List<PlutoChannel>,
	channelId: String,
	onSwitch: (String) -> Unit,
	onPrevious: () -> Unit,
	onExit: () -> Unit,
) {
	val context = LocalContext.current
	val playerScope = rememberCoroutineScope()
	// zweimal OK schnell hintereinander = letzter Sender; einfaches OK erst nach kurzer Wartezeit (Info ein/aus)
	var lastOk by remember { mutableLongStateOf(0L) }
	var longOk by remember { mutableStateOf(false) }
	var pendingInfo by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
	val lifecycleOwner = LocalLifecycleOwner.current
	val focus = remember { FocusRequester() }
	var status by remember { mutableStateOf("") }
	var infoTick by remember { mutableIntStateOf(0) }
	var showInfo by remember { mutableStateOf(true) }
	var restartTick by remember { mutableIntStateOf(0) }
	var retries by remember { mutableIntStateOf(0) }
	var freshSession by remember { mutableStateOf(false) }
	var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
	// Senderleiste links über dem laufenden Bild (◀), wie im Jellyfin-Live-TV-Player
	var panelOpen by remember { mutableStateOf(false) }
	val loadingText = stringResource(R.string.tt_multiview_loading)
	val errorText = stringResource(R.string.tt_multiview_error)
	val channel = channels.firstOrNull { it.id == channelId }

	// Pluto liefert HLS mit AES-128; Weiterleitungen zwischen den CDNs zulassen. User-Agent wird je Sender gesetzt
	// (Favoriten mischen Angebote mit unterschiedlicher Kennung)
	val http = remember { DefaultHttpDataSource.Factory().setUserAgent(provider.userAgent).setAllowCrossProtocolRedirects(true) }
	// Ton: TV-Listen (Sat/Kabel per IPTV) senden bei ARD, ZDF, 3sat … MP2, oft auch AC-3 – viele Fernseher haben dafür
	// keinen Decoder, dann läuft das Bild stumm. Wie im Jellyfin-Player springt der FFmpeg-Decoder ein (Gerät zuerst).
	val renderers = remember {
		androidx.media3.exoplayer.DefaultRenderersFactory(context)
			.setEnableDecoderFallback(true)
			.setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
	}
	val player = remember {
		ExoPlayer.Builder(context, renderers)
			.setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(http))
			.build()
			.apply {
				setAudioAttributes(AudioAttributes.Builder().setUsage(androidx.media3.common.C.USAGE_MEDIA)
					.setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
				playWhenReady = true
			}
	}

	DisposableEffect(player) {
		val listener = object : Player.Listener {
			override fun onPlayerError(error: PlaybackException) {
				Timber.w(error, "TV-Liste: Wiedergabefehler (%s), Versuch %d", provider.title, retries + 1)
				// erst neu versuchen (z. B. Sitzung abgelaufen, aus dem Live-Fenster gefallen), dann melden
				if (retries < 2) {
					retries++
					freshSession = true
					restartTick++
				} else status = errorText
			}
			override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) { status = ""; retries = 0 } }
		}
		player.addListener(listener)
		onDispose { player.removeListener(listener); player.release() }
	}

	// App im Hintergrund: Stream anhalten; zurück im Vordergrund neu öffnen
	DisposableEffect(lifecycleOwner) {
		var stopped = false
		val observer = LifecycleEventObserver { _, event ->
			when (event) {
				Lifecycle.Event.ON_STOP -> { stopped = true; player.stop() }
				Lifecycle.Event.ON_START -> if (stopped) { stopped = false; restartTick++ }
				else -> Unit
			}
		}
		lifecycleOwner.lifecycle.addObserver(observer)
		onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
	}

	ScreensaverLock(enabled = true)

	// Sender öffnen (Stream-Adresse erst jetzt mit gültiger Sitzung bauen)
	LaunchedEffect(channelId, restartTick) {
		status = loadingText
		runCatching {
			if (freshSession) { freshSession = false; provider.invalidateSession() }
			val url = provider.streamUrl(channelId)
			http.setUserAgent(provider.userAgentFor(channelId))
			player.setMediaItem(MediaItem.Builder().setUri(url).setMimeType(provider.mimeTypeFor(channelId, url)).build())
			player.prepare()
			player.play()
		}.onFailure { Timber.w(it, "TV-Liste: Sender %s (%s) nicht startbar", channelId, provider.title); status = errorText }
	}

	// Infoeinblendung beim Umschalten / auf OK, nach 6 s wieder aus
	LaunchedEffect(channelId) { retries = 0; showInfo = true; infoTick++ }
	LaunchedEffect(infoTick) {
		now = System.currentTimeMillis()
		if (showInfo) { delay(6000); showInfo = false }
	}

	LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

	fun switch(step: Int) {
		if (channels.isEmpty()) return
		val i = channels.indexOfFirst { it.id == channelId }.coerceAtLeast(0)
		onSwitch(channels[(i + step + channels.size) % channels.size].id)
	}

	Box(
		Modifier
			.fillMaxSize()
			.background(Color.Black)
			.focusRequester(focus)
			.onPreviewKeyEvent { e ->
				// Senderleiste offen: Tasten gehören ihr
				if (panelOpen) return@onPreviewKeyEvent false
				val down = e.type == KeyEventType.KeyDown
				when (e.nativeKeyEvent.keyCode) {
					// ◀ = Senderleiste mit Programm (▶ in der Leiste), Bild läuft weiter
					KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) { showInfo = false; panelOpen = true }; true }
					// ▲ / Kanal + = nächster Sender der Kategorie (wie im Live-TV-Player), ▼ / Kanal − = vorheriger
					KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { if (down) switch(1); true }
					KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { if (down) switch(-1); true }
					KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_BOOKMARK -> { if (!down) toggleFavorite(context, provider, channelId); true }
					KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_INFO -> {
						// lang gedrückt = Favorit an/aus (Loslassen danach nicht als OK werten)
						if (down && e.nativeKeyEvent.repeatCount == 1) {
							longOk = true
							pendingInfo?.cancel()
							toggleFavorite(context, provider, channelId)
						} else if (!down && longOk) {
							longOk = false
						} else if (!down) {
							val t = SystemClock.uptimeMillis()
							if (t - lastOk < DOUBLE_OK_MS) {
								pendingInfo?.cancel()
								lastOk = 0L
								onPrevious()
							} else {
								lastOk = t
								pendingInfo = playerScope.launch { delay(DOUBLE_OK_MS); showInfo = !showInfo; infoTick++ }
							}
						}
						true
					}
					// Zurück beim Drücken auswerten (Loslassen schluckt die Liste)
					KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> { if (down) onExit(); true }
					KeyEvent.KEYCODE_DPAD_RIGHT -> true
					else -> false
				}
			}
			.focusable()
	) {
		AndroidView(
			factory = { ctx ->
				PlayerView(ctx).apply {
					useController = false
					resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
					keepScreenOn = true
					isFocusable = false
					this.player = player
				}
			},
			modifier = Modifier.fillMaxSize(),
		)

		if (status.isNotEmpty()) Text(
			status,
			modifier = Modifier.align(Alignment.Center).background(Color(0xAA000000), RoundedCornerShape(8.dp)).padding(horizontal = 16.dp, vertical = 8.dp),
			color = Color(0xFFE5E7EB), fontSize = 20.sp,
		)

		if (showInfo && channel != null && !panelOpen) PlayerInfo(provider, channel, now, Modifier.align(Alignment.BottomCenter))

		if (panelOpen) FastChannelPanel(
			provider = provider,
			title = channel?.category ?: provider.title,
			channels = channels,
			current = channelId,
			onPick = { id ->
				panelOpen = false
				runCatching { focus.requestFocus() }
				if (id != channelId) onSwitch(id) else { showInfo = true; infoTick++ }
			},
			onClose = { panelOpen = false; runCatching { focus.requestFocus() } },
			onExit = { panelOpen = false; onExit() },
		)
	}
}

/** Infoeinblendung im Player: Logo, Sender, laufende Sendung mit Restzeit und Fortschritt, nächste Sendung. */
@Composable
private fun PlayerInfo(source: TtFastProvider, channel: PlutoChannel, now: Long, modifier: Modifier) {
	// Favoriten: Logo des Angebots, aus dem der Sender stammt
	val provider = (if (source === TtFavoritesTv) TtFavoritesTv.providerOf(channel.id) else null) ?: source
	val (current, next) = channel.nowNext(now)
	Column(
		modifier
			.fillMaxWidth()
			.padding(horizontal = 48.dp, vertical = 20.dp)
			.background(Color(0xD9111827), RoundedCornerShape(14.dp))
			.padding(18.dp)
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			ChannelLogo(channel, 150)
			Spacer(Modifier.width(18.dp))
			Column(Modifier.weight(1f)) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					Text(
						if (channel.number > 0) "${channel.number}  ${channel.name}" else channel.name,
						color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
						modifier = Modifier.weight(1f, fill = false),
					)
					Spacer(Modifier.width(12.dp))
					Box(Modifier.background(provider.logoBackground, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 3.dp)) {
						Image(painterResource(provider.logo), null, modifier = Modifier.height(provider.logoHeight.dp).width(provider.logoWidth.dp))
					}
					Spacer(Modifier.width(8.dp))
					Text(channel.category, color = Grau, fontSize = 15.sp, maxLines = 1)
				}
				if (current != null) {
					Text(
						"${time(current.start)}–${time(current.stop)}  ${current.title}",
						color = Color(0xFFE5E7EB), fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
					)
					current.subtitle?.let { Text(it, color = Grau, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
					Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
						Fortschritt(anteil(current.start, current.stop, now), Modifier.width(320.dp), hoehe = 4.dp, spur = SpurDunkel)
						Spacer(Modifier.width(10.dp))
						Text(remaining(current, now), color = Grau, fontSize = 14.sp)
					}
				} else Text(stringResource(R.string.tt_pluto_no_programme), color = Grau, fontSize = 17.sp)
				if (next != null) Text(
					stringResource(R.string.tt_pluto_next, time(next.start), next.title),
					color = Grau, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
				)
			}
			Spacer(Modifier.width(18.dp))
			TtUhr(Modifier.align(Alignment.Top))
		}
		Text(stringResource(R.string.tt_pluto_player_hint), color = Color(0xFF6B7280), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
	}
}
