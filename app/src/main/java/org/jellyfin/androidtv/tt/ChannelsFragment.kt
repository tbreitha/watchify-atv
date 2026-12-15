package org.jellyfin.androidtv.tt

import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.ViewGroup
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import androidx.fragment.compose.content
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.constant.Extras
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.composable.AsyncImage
import org.jellyfin.androidtv.ui.navigation.Destinations
import org.jellyfin.androidtv.ui.navigation.NavigationRepository
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbar
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbarActiveButton
import org.jellyfin.androidtv.util.PlaybackHelper
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.client.extensions.liveTvApi
import org.jellyfin.sdk.api.client.extensions.userViewsApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.CollectionType
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.koin.compose.koinInject
import java.time.LocalDateTime
import java.util.UUID

/**
 * Live TV – Kanäle im Aufbau der TV-Listen: links die Senderlisten (Tuner-Tags des Servers, dazu „Alle Sender“,
 * Programmführer und Übersicht), rechts die Sender der markierten Liste mit Logo, laufender Sendung, Fortschritt,
 * Restzeit und nächster Sendung. Das Markieren einer Liste wählt sie auch für den Player (Kanal +/−, Senderleiste).
 */
class ChannelsFragment : Fragment() {
	/** Zählt jedes Wiedersichtbarwerden (z. B. Zurück aus der Wiedergabe) – dann Fokus neu setzen. */
	private val resumeTick = kotlinx.coroutines.flow.MutableStateFlow(0)

	override fun onResume() {
		super.onResume()
		resumeTick.value += 1
	}

	override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?) = content {
		val folder = remember {
			arguments?.getString(Extras.Folder)?.let { runCatching { Json.decodeFromString<BaseItemDto>(it) }.getOrNull() }
		}
		Column(Modifier.fillMaxSize()) {
			MainToolbar(MainToolbarActiveButton.LiveTv)
			ChannelsScreen(folder, resumeTick)
		}
	}
}

/** Eine Senderliste links: Tag ("" = alle Sender), Anzeigename und ihre Sender. */
private class Liste(val tag: String, val name: String, val channels: List<BaseItemDto>)

@Composable
private fun ChannelsScreen(folder: BaseItemDto?, resumeTick: kotlinx.coroutines.flow.StateFlow<Int>) {
	val tick by resumeTick.collectAsState()
	val api = koinInject<ApiClient>()
	val channelLists = koinInject<ChannelLists>()
	val navigation = koinInject<NavigationRepository>()
	val playbackHelper = koinInject<PlaybackHelper>()
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	val selected by channelLists.selected.collectAsState()
	var tags by remember { mutableStateOf<List<String>>(emptyList()) }
	val konto = remember(api) { "${api.baseUrl}|${api.accessToken}".hashCode().toString() }
	val gespeichert = TtListenSpeicher.liveKonto == konto
	var all by remember { mutableStateOf(if (gespeichert) TtListenSpeicher.liveSender else null) }
	var next by remember { mutableStateOf(if (gespeichert) TtListenSpeicher.liveNaechste else emptyMap()) }
	var jetzt by remember { mutableStateOf(LocalDateTime.now()) }
	val allLabel = stringResource(R.string.tt_all_channels)

	LaunchedEffect(Unit) {
		tags = channelLists.loadTags(api)
		if (selected.isNotBlank() && tags.none { it.equals(selected, true) }) channelLists.select("")
	}

	// alle Sender (mit Tags) laden – bei jeder Rückkehr sofort (zuletzt gesehener Sender), danach jede Minute.
	// Noch nichts da (erster Aufruf seit App-Start): erst schnell ohne laufende Sendung (Server ~0,3 s statt ~2 s)
	LaunchedEffect(tick) {
		if (all == null) withContext(Dispatchers.IO) {
			runCatching {
				api.liveTvApi.getLiveTvChannels(
					addCurrentProgram = false,
					fields = setOf(ItemFields.TAGS),
					enableImageTypes = setOf(ImageType.PRIMARY),
					imageTypeLimit = 1,
					sortBy = setOf(ItemSortBy.SORT_NAME),
				).content.items
			}.getOrNull()
		}?.let { if (all == null) all = it }
		while (true) {
			val loaded = withContext(Dispatchers.IO) {
				runCatching {
					api.liveTvApi.getLiveTvChannels(
						addCurrentProgram = true,
						fields = setOf(ItemFields.TAGS),
						enableImageTypes = setOf(ImageType.PRIMARY),
						imageTypeLimit = 1,
						sortBy = setOf(ItemSortBy.SORT_NAME),
					).content.items
				}.getOrNull()
			}
			if (loaded != null) {
				all = loaded
				TtListenSpeicher.liveKonto = konto
				TtListenSpeicher.liveSender = loaded
				jetzt = LocalDateTime.now()
			}
			delay(60_000)
		}
	}

	// Listen: Tags des Servers, dahinter „Alle Sender“
	val lists = remember(all, tags, allLabel) {
		val a = all ?: return@remember null
		tags.map { Liste(it, it, channelLists.filter(a, it)) } + Liste("", allLabel, a)
	}

	// nächste Sendung nur für die markierte Liste holen (in Paketen – „Alle Sender“ können Tausende sein);
	// bei Listenwechsel und bei jedem Neuladen der Sender
	val shown = lists?.firstOrNull { it.tag.equals(selected, true) } ?: lists?.firstOrNull()
	LaunchedEffect(shown?.tag, all) {
		val ids = shown?.channels?.map { it.id } ?: return@LaunchedEffect
		// Pakete gleichzeitig abfragen
		coroutineScope {
			ids.chunked(500).map { chunk -> async { loadNextProgrammes(api, chunk) } }.awaitAll()
		}.filterNotNull().forEach { next = next + it }
		TtListenSpeicher.liveNaechste = next
	}

	when {
		lists == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
			Text(stringResource(R.string.loading), color = Grau, fontSize = 20.sp)
		}
		else -> LiveBrowser(
			lists = lists,
			selected = lists.indexOfFirst { it.tag.equals(selected, true) }.coerceAtLeast(0),
			onSelect = { channelLists.select(lists[it].tag) },
			next = next,
			jetzt = jetzt,
			tick = tick,
			api = api,
			channelLists = channelLists,
			onPlay = { c ->
				channelLists.lastChannelId = c.id.toString()
				playbackHelper.retrieveAndPlay(c.id, false, context)
			},
			onGuide = { navigation.navigate(Destinations.liveTvGuide) },
			onOverview = {
				scope.launch {
					val live = folder ?: withContext(Dispatchers.IO) {
						runCatching { api.userViewsApi.getUserViews().content.items.firstOrNull { it.collectionType == CollectionType.LIVETV } }.getOrNull()
					}
					if (live != null) navigation.navigate(Destinations.librarySmartScreen(live))
				}
			},
		)
	}
}

@Composable
private fun LiveBrowser(
	lists: List<Liste>,
	selected: Int,
	onSelect: (Int) -> Unit,
	next: Map<UUID, Naechste>,
	jetzt: LocalDateTime,
	tick: Int,
	api: ApiClient,
	channelLists: ChannelLists,
	onPlay: (BaseItemDto) -> Unit,
	onGuide: () -> Unit,
	onOverview: () -> Unit,
) {
	val scope = rememberCoroutineScope()
	val catState = rememberLazyListState()
	val chState = rememberLazyListState()
	val catRequesters = remember(lists.size) { List(lists.size) { FocusRequester() } }
	val channels = lists.getOrNull(selected)?.channels.orEmpty()
	val chRequesters = remember(channels.size, selected) { List(channels.size) { FocusRequester() } }
	var focusedChannel by remember(selected) { mutableIntStateOf(0) }

	suspend fun focusChannel(index: Int) {
		if (index !in chRequesters.indices) return
		if (chState.layoutInfo.visibleItemsInfo.none { it.index == index }) chState.scrollToItem((index - 2).coerceAtLeast(0))
		chRequesters[index].requestFocusSoon()
	}

	suspend fun focusCategory() {
		if (selected !in catRequesters.indices) return
		if (catState.layoutInfo.visibleItemsInfo.none { it.index == selected }) catState.scrollToItem(selected)
		catRequesters[selected].requestFocusSoon()
	}

	// andere Liste markiert: Senderspalte von oben zeigen (der erste Lauf beim Öffnen übernimmt der Fokus-Effekt)
	var shownList by remember { mutableIntStateOf(selected) }
	LaunchedEffect(selected) {
		if (selected != shownList) { shownList = selected; chState.scrollToItem(0) }
	}

	// Fokus beim Öffnen und bei jeder Rückkehr aus der Wiedergabe auf den zuletzt gesehenen Sender der Liste:
	// laut Server (auch wenn im Player umgeschaltet wurde) oder der in der App gemerkte, je nachdem was neuer ist
	var handledTick by remember { mutableIntStateOf(-1) }
	LaunchedEffect(tick, channels.isNotEmpty()) {
		if (handledTick == tick || channels.isEmpty()) return@LaunchedEffect
		handledTick = tick
		val recent = LocalDateTime.now().minusHours(12)
		val server = channels.withIndex()
			.filter { (_, c) -> c.userData?.lastPlayedDate?.isAfter(recent) == true }
			.maxByOrNull { (_, c) -> c.userData?.lastPlayedDate!! }
		val byApp = channels.indexOfFirst { it.id.toString() == channelLists.lastChannelId }.takeIf { it >= 0 }
		val serverAt = server?.value?.userData?.lastPlayedDate?.atZone(java.time.ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: 0L
		val target = when {
			byApp != null && channelLists.lastChannelAt >= serverAt -> byApp
			server != null -> server.index
			else -> byApp
		}
		// nach dem Wiederaufbau setzt die App den Fokus selbst auf die obere Leiste – kurz warten, dann übernehmen
		delay(250)
		if (target != null) {
			focusedChannel = target
			focusChannel(target)
		} else focusCategory()
	}

	Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, bottom = 16.dp)) {
		Row(Modifier.weight(1f)) {
			// Senderlisten
			LazyColumn(
				state = catState,
				modifier = Modifier.width(330.dp).fillMaxHeight(),
				contentPadding = PaddingValues(vertical = 8.dp),
				verticalArrangement = Arrangement.spacedBy(6.dp),
			) {
				itemsIndexed(lists, key = { _, l -> "tag:" + l.tag }) { index, liste ->
					var focused by remember { mutableStateOf(false) }
					val (c1, c2) = KategorieFarben[index % KategorieFarben.size]
					Row(
						Modifier
							.fillMaxWidth()
							.focusRequester(catRequesters[index])
							.onFocusChanged { focused = it.isFocused; if (it.isFocused && index != selected) onSelect(index) }
							.onPreviewKeyEvent { e ->
								if (e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || isOk(e.nativeKeyEvent.keyCode)) {
									if (e.type == KeyEventType.KeyDown) scope.launch {
										focusChannel(focusedChannel.coerceIn(0, (channels.size - 1).coerceAtLeast(0)))
									}
									true
								} else false
							}
							.background(
								when {
									focused -> Color(0xFF374151)
									index == selected -> Color(0xFF1F2937)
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
								painterResource(R.drawable.ic_tt_cat_live_tv), null,
								modifier = Modifier.size(28.dp), colorFilter = ColorFilter.tint(Color.White),
							)
						}
						Spacer(Modifier.width(12.dp))
						Column(Modifier.weight(1f)) {
							Text(liste.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
							Text(stringResource(R.string.tt_pluto_channel_count, liste.channels.size), color = Grau, fontSize = 13.sp)
						}
					}
				}
				// Programmführer und klassische Übersicht als letzte Einträge
				item(key = "_guide") { ExtraEntry("▦", stringResource(R.string.lbl_live_tv_guide), onGuide) }
				item(key = "_overview") { ExtraEntry("☰", stringResource(R.string.tt_overview), onOverview) }
			}

			Spacer(Modifier.width(24.dp))

			// Sender der Liste
			LazyColumn(
				state = chState,
				modifier = Modifier.weight(1f).fillMaxHeight(),
				contentPadding = PaddingValues(vertical = 8.dp),
				verticalArrangement = Arrangement.spacedBy(6.dp),
			) {
				itemsIndexed(channels, key = { _, c -> c.id }) { index, channel ->
					var focused by remember { mutableStateOf(false) }
					// OK wurde hier gedrückt (nicht nur losgelassen, z. B. nach OK auf „Live TV“ in der Leiste)
					var okDown by remember { mutableStateOf(false) }
					Row(
						Modifier
							.fillMaxWidth()
							.focusRequester(chRequesters.getOrElse(index) { FocusRequester() })
							.onFocusChanged { focused = it.isFocused; if (it.isFocused) focusedChannel = index else okDown = false }
							.onPreviewKeyEvent { e ->
								val code = e.nativeKeyEvent.keyCode
								when {
									code == KeyEvent.KEYCODE_DPAD_LEFT -> {
										if (e.type == KeyEventType.KeyDown) scope.launch { focusCategory() }
										true
									}
									isOk(code) -> {
										if (e.type == KeyEventType.KeyDown) okDown = true
										else if (e.type == KeyEventType.KeyUp && okDown) { okDown = false; onPlay(channel) }
										true
									}
									// Kanal +/− bzw. Bild auf/ab: seitenweise blättern
									pageStep(code) != null -> {
										if (e.type == KeyEventType.KeyDown && channels.isNotEmpty()) {
											val page = (chState.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)
											val target = (index + pageStep(code)!! * page).coerceIn(0, channels.lastIndex)
											scope.launch { chState.scrollToItem((target - 2).coerceAtLeast(0)); focusChannel(target) }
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
						LiveChannelRow(api, channel, next[channel.id], jetzt)
					}
				}
			}
		}
		Text(stringResource(R.string.tt_live_list_hint), color = Grau, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
	}
}

/** Zusatzeintrag unter den Senderlisten (Programmführer, Übersicht). */
@Composable
private fun ExtraEntry(symbol: String, label: String, onClick: () -> Unit) {
	var focused by remember { mutableStateOf(false) }
	var okDown by remember { mutableStateOf(false) }
	Row(
		Modifier
			.fillMaxWidth()
			.onFocusChanged { focused = it.isFocused; if (!it.isFocused) okDown = false }
			.onPreviewKeyEvent { e ->
				if (isOk(e.nativeKeyEvent.keyCode)) {
					if (e.type == KeyEventType.KeyDown) okDown = true
					else if (e.type == KeyEventType.KeyUp && okDown) { okDown = false; onClick() }
					true
				} else false
			}
			.background(if (focused) Color(0xFF374151) else Color.Transparent, RoundedCornerShape(10.dp))
			.border(if (focused) 2.dp else 0.dp, if (focused) Akzent else Color.Transparent, RoundedCornerShape(10.dp))
			.focusable()
			.padding(horizontal = 10.dp, vertical = 12.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(symbol, color = Color.White, fontSize = 22.sp, modifier = Modifier.width(44.dp), textAlign = TextAlign.Center)
		Spacer(Modifier.width(12.dp))
		Text(label, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
	}
}

/** Senderzeile wie bei den TV-Listen: Logo, Nummer/Name, laufende Sendung mit Restzeit und Fortschritt, danach. */
@Composable
private fun RowScope.LiveChannelRow(api: ApiClient, channel: BaseItemDto, danach: Naechste?, jetzt: LocalDateTime) {
	Box(
		Modifier.width(112.dp).height(63.dp).background(Color(0xFF1F2937), RoundedCornerShape(8.dp)).padding(6.dp),
		contentAlignment = Alignment.Center,
	) {
		val tag = channel.imageTags?.get(ImageType.PRIMARY)
		if (tag != null) AsyncImage(
			url = api.imageApi.getItemImageUrl(itemId = channel.id, imageType = ImageType.PRIMARY, tag = tag, maxHeight = 120),
			aspectRatio = 5f / 3f,
			modifier = Modifier.fillMaxSize(),
		) else Text(channel.name.orEmpty().take(2), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
	}
	Spacer(Modifier.width(14.dp))
	Column(Modifier.weight(1f)) {
		Text(
			listOfNotNull(channel.channelNumber, channel.name).joinToString("  "),
			color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
		)
		val p = channel.currentProgram?.takeIf { it.name != null && it.endDate?.isAfter(jetzt) != false }
		if (p != null) {
			val zeit = listOfNotNull(p.startDate?.format(uhr), p.endDate?.format(uhr)).joinToString("–")
			val rest = p.endDate?.let { " · " + restzeit((java.time.Duration.between(jetzt, it).seconds + 59) / 60) }.orEmpty()
			Text("$zeit  ${p.name}$rest", color = Color(0xFFE5E7EB), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
			Fortschritt(anteil(p.startDate, p.endDate), Modifier.padding(top = 4.dp).width(260.dp), hoehe = 4.dp, spur = SpurDunkel)
		} else Text(stringResource(R.string.tt_pluto_no_programme), color = Grau, fontSize = 15.sp)
		if (danach?.name != null) Text(
			stringResource(R.string.tt_pluto_next, danach.start?.format(uhr).orEmpty(), danach.name),
			color = Grau, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
		)
	}
}
