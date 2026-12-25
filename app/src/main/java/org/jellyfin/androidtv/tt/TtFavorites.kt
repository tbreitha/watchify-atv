package org.jellyfin.androidtv.tt

import android.content.Context
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.jellyfin.androidtv.R
import org.json.JSONArray

/**
 * Tuner-Tags: Favoriten und „Zuletzt gesehen“ über alle Angebote ohne Server (TV-Listen, Pluto TV, Samsung TV Plus,
 * Rakuten TV). Gemerkt wird je Sender „Angebot|Sender-ID“; angezeigt werden die Sender mit aktuellem Programm, dafür
 * lädt der Favoriten-Bildschirm die betroffenen Angebote (bzw. nimmt deren zuletzt geladene Senderliste).
 */
object TtFavorites {
	private const val PREFS = "tt_favorites"
	private const val KEY_FAV = "favorites"
	private const val KEY_RECENT = "recent"
	private const val MAX_RECENT = 20

	/** Angebote mit Kennung (Kennung steht vor dem „|“ im gespeicherten Schlüssel). */
	val sources: Map<String, TtFastProvider> = linkedMapOf(
		"m3u" to TtM3uTv,
		"pluto" to TtPluto,
		"samsung" to TtSamsungTv,
		"rakuten" to TtRakutenTv,
	)

	private var appContext: Context? = null
	private val _favorites = MutableStateFlow<List<String>>(emptyList())
	private val _recent = MutableStateFlow<List<String>>(emptyList())

	/** Favoriten in der Reihenfolge des Hinzufügens. */
	val favorites: StateFlow<List<String>> get() = _favorites
	val recent: StateFlow<List<String>> get() = _recent

	/** Zuletzt geladene Senderliste je Angebot (spart doppelte Abrufe) mit Zeitpunkt. */
	private val cache = HashMap<String, Pair<Long, List<PlutoChannel>>>()

	fun init(context: Context) {
		if (appContext != null) return
		val app = context.applicationContext
		appContext = app
		TtM3uTv.init(app)
		val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		_favorites.value = readList(prefs.getString(KEY_FAV, null))
		_recent.value = readList(prefs.getString(KEY_RECENT, null))
	}

	/** Schlüssel eines Senders („pluto|abc“); im Favoriten-Bildschirm ist die Sender-ID schon der Schlüssel. */
	fun keyOf(provider: TtFastProvider, channelId: String): String? =
		if (provider === TtFavoritesTv) channelId
		else sources.entries.firstOrNull { it.value === provider }?.key?.let { "$it|$channelId" }

	fun isFavorite(provider: TtFastProvider, channelId: String): Boolean = keyOf(provider, channelId) in _favorites.value

	/** Favorit an/aus; true = jetzt Favorit. */
	fun toggle(provider: TtFastProvider, channelId: String): Boolean {
		val key = keyOf(provider, channelId) ?: return false
		val now = key !in _favorites.value
		_favorites.value = if (now) _favorites.value + key else _favorites.value - key
		persist()
		return now
	}

	/** Gespielten Sender vorn in „Zuletzt gesehen“ eintragen. */
	fun played(provider: TtFastProvider, channelId: String) {
		val key = keyOf(provider, channelId) ?: return
		_recent.value = (listOf(key) + (_recent.value - key)).take(MAX_RECENT)
		persist()
	}

	/** Zuletzt gespielter Sender eines Angebots (Sender-ID) oder null. */
	fun lastPlayed(provider: TtFastProvider): String? {
		val source = sources.entries.firstOrNull { it.value === provider }?.key ?: return null
		return _recent.value.firstOrNull { it.startsWith("$source|") }?.substringAfter('|')
	}

	/** Geladene Senderliste eines Angebots merken (vom normalen Senderbildschirm). */
	fun remember(provider: TtFastProvider, channels: List<PlutoChannel>) {
		val source = sources.entries.firstOrNull { it.value === provider }?.key ?: return
		synchronized(cache) { cache[source] = System.currentTimeMillis() to channels }
		// Sprachbefehle (Alexa): Senderliste dauerhaft merken – Schreiben nicht im Hauptthread
		appContext?.let { ctx -> Thread { TtVoiceCommand.remember(ctx, source, channels) }.start() }
	}

	/** Alle gespeicherten Favoriten ersetzen (Wiederherstellen einer Sicherung). */
	fun replaceFavorites(keys: List<String>) {
		_favorites.value = keys.filter { it.substringBefore('|') in sources }.distinct()
		persist()
	}

	internal suspend fun channels(source: String): List<PlutoChannel>? {
		val provider = sources[source] ?: return null
		synchronized(cache) { cache[source] }?.let { (at, list) ->
			// M3U-Sender kennen ihre Stream-Adresse nur nach einem Laden in diesem Prozess – Cache gilt trotzdem,
			// weil remember() erst nach erfolgreichem load() gerufen wird
			if (System.currentTimeMillis() - at < provider.reloadMs) return list
		}
		return runCatching { provider.load() }.getOrNull()?.also { remember(provider, it) }
	}

	private fun persist() {
		val app = appContext ?: return
		app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
			.putString(KEY_FAV, JSONArray(_favorites.value).toString())
			.putString(KEY_RECENT, JSONArray(_recent.value).toString())
			.apply()
	}

	private fun readList(raw: String?): List<String> = runCatching {
		val a = JSONArray(raw ?: return emptyList())
		(0 until a.length()).map { a.getString(it) }
	}.getOrDefault(emptyList())
}

/**
 * Favoriten-Bildschirm als eigenes „Angebot“: Kategorien „Favoriten“ und „Zuletzt gesehen“, Sender aus allen Angeboten.
 * Sender-IDs sind hier die Schlüssel „Angebot|ID“; Stream, User-Agent und Stream-Art kommen vom jeweiligen Angebot.
 */
object TtFavoritesTv : TtFastProvider {
	override val title = "Favoriten"
	override val logo = R.drawable.ic_tt_fav_logo
	override val logoBackground = Color(0xFFB45309)
	override val logoWidth get() = 22
	override val logoHeight get() = 22
	override val reloadMs = 60 * 60_000L

	const val CATEGORY_FAVORITES = "★ Favoriten"
	const val CATEGORY_RECENT = "Zuletzt gesehen"

	override suspend fun load(): List<PlutoChannel> = withContext(Dispatchers.IO) {
		val fav = TtFavorites.favorites.value
		val recent = TtFavorites.recent.value
		val needed = (fav + recent).map { it.substringBefore('|') }.distinct()
		val loaded = coroutineScope {
			needed.map { s -> async { s to TtFavorites.channels(s) } }.awaitAll()
		}.toMap()
		fun find(key: String): PlutoChannel? {
			val source = key.substringBefore('|')
			val id = key.substringAfter('|')
			return loaded[source]?.firstOrNull { it.id == id }
		}
		val result = ArrayList<PlutoChannel>()
		fav.forEachIndexed { i, key -> find(key)?.let { result += it.copy(id = key, number = i + 1, category = CATEGORY_FAVORITES) } }
		recent.forEach { key -> find(key)?.let { result += it.copy(id = key, number = 0, category = CATEGORY_RECENT) } }
		result
	}

	private fun split(channelId: String): Pair<TtFastProvider, String> =
		(TtFavorites.sources[channelId.substringBefore('|')] ?: error("Angebot unbekannt")) to channelId.substringAfter('|')

	override suspend fun streamUrl(channelId: String): String {
		val (provider, id) = split(channelId)
		return provider.streamUrl(id)
	}

	override fun userAgentFor(channelId: String): String =
		TtFavorites.sources[channelId.substringBefore('|')]?.userAgent ?: userAgent

	// null vom Angebot heißt „Player erkennt selbst“ (MPEG-TS der TV-Listen) – nicht durch HLS ersetzen
	override fun mimeTypeFor(channelId: String, url: String): String? {
		val provider = TtFavorites.sources[channelId.substringBefore('|')] ?: return mimeType(url)
		return provider.mimeType(url)
	}

	override suspend fun invalidateSession() {
		TtFavorites.sources.values.forEach { it.invalidateSession() }
	}

	/**
	 * Ganze Liste, aus der ein Favorit stammt (gleiche Kategorie/Gruppe im echten Angebot), mit Favoriten-Schlüsseln
	 * als IDs – für Senderleiste und ▲/▼ im Player, damit man von einem Favoriten aus durch dessen Liste schalten kann.
	 */
	suspend fun sourceListOf(key: String): List<PlutoChannel>? = withContext(Dispatchers.IO) {
		val source = key.substringBefore('|')
		val id = key.substringAfter('|')
		val list = TtFavorites.channels(source) ?: return@withContext null
		val category = list.firstOrNull { it.id == id }?.category ?: return@withContext null
		list.filter { it.category == category }.map { it.copy(id = "$source|${it.id}") }
	}

	/** Angebot eines Senders (für die Infoeinblendung: Logo des echten Angebots). */
	fun providerOf(channelId: String): TtFastProvider? = TtFavorites.sources[channelId.substringBefore('|')]
}
