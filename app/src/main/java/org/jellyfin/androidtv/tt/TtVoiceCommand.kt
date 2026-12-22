package org.jellyfin.androidtv.tt

import android.content.Context
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.liveTvApi
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File

/**
 * Tuner-Tags: Sprachbefehle von außen (Alexa-Skill „Watchify“) über den Jellyfin-Server.
 *
 * Der Skill-Dienst schickt an die Sitzung des Fernsehers einen Befehl „SendString“ mit dem Text
 * `watchify:sender:<Name>`. Gesucht wird wie bei der Sprachsuche in Android Auto: Jellyfin-Sender und eigene
 * TV-Listen zuerst, dann Pluto TV, Samsung TV Plus und Rakuten TV.
 *
 * Die Senderlisten ändern sich so gut wie nie (nur das Programm) – Namen, Nummern und IDs werden deshalb dauerhaft
 * gemerkt ([INDEX_FILE]) und die Suche läuft sofort darin. Aufgefrischt wird im Hintergrund nach einem Befehl
 * (höchstens alle [REFRESH_MS]) und immer, wenn die App eine Liste ohnehin lädt ([remember]).
 */
object TtVoiceCommand {
	const val PREFIX = "watchify:"
	private const val STRONG = 70
	private const val FAST_TIMEOUT_MS = 15_000L
	private const val REFRESH_MS = 6 * 60 * 60_000L
	private const val INDEX_FILE = "tt_voice_channels.json"
	private const val JELLYFIN = "jellyfin"

	/** Ein gemerkter Sender: Quelle (jellyfin, m3u, pluto …), ID, Name, Nummer. */
	private data class Entry(val source: String, val id: String, val name: String, val number: String?)

	private var appContext: Context? = null
	private var index: MutableMap<String, Pair<Long, List<Entry>>>? = null

	/** true = Befehl für Watchify (wird hier erledigt, kein Hinweis-Toast). */
	fun handle(context: Context, api: ApiClient, text: String?): Boolean {
		if (text == null || !text.startsWith(PREFIX)) return false
		appContext = context.applicationContext
		val rest = text.removePrefix(PREFIX)
		val command = rest.substringBefore(':')
		val arg = rest.substringAfter(':', "").trim()
		Timber.i("Sprachbefehl von außen: %s %s", command, arg)
		when (command) {
			"sender" -> if (arg.isNotEmpty()) MainScope().launch { switch(context.applicationContext, api, arg) }
			else -> Timber.w("Unbekannter Sprachbefehl: %s", command)
		}
		return true
	}

	/** Sender aus einem Startlink (watchify://sender/…), der beim nächsten Erscheinen der Startseite gestartet wird. */
	@Volatile
	private var pending: String? = null

	/** Startlink annehmen; läuft die Startseite schon, gleich umschalten. */
	fun link(context: Context, uri: android.net.Uri) {
		if (uri.host != "sender") return
		val name = uri.path.orEmpty().trim('/').ifEmpty { uri.getQueryParameter("name").orEmpty() }.trim()
		if (name.isEmpty()) return
		Timber.i("Startlink: sender %s", name)
		pending = name
	}

	/** Von TtReminders, sobald die Startseite (MainActivity) sichtbar ist: gemerkten Startlink ausführen. */
	fun runPending(activity: android.app.Activity) {
		val name = pending ?: return
		pending = null
		val api = runCatching { org.koin.java.KoinJavaComponent.get<ApiClient>(ApiClient::class.java) }.getOrNull() ?: return
		appContext = activity.applicationContext
		// Startseite kurz fertig aufbauen lassen, dann umschalten
		MainScope().launch {
			kotlinx.coroutines.delay(1500)
			switch(activity.applicationContext, api, name)
		}
	}

	/** Vom Senderbildschirm: frisch geladene Liste eines Angebots für die Sprachsuche merken. */
	fun remember(context: Context, source: String, channels: List<PlutoChannel>) {
		appContext = context.applicationContext
		put(source, channels.map { Entry(source, it.id, it.name, null) })
	}

	private suspend fun switch(context: Context, api: ApiClient, query: String) {
		val hit = withContext(Dispatchers.IO) {
			val t0 = System.currentTimeMillis()
			find(context, api, query).also { Timber.i("Sprachbefehl: Suche %d ms", System.currentTimeMillis() - t0) }
		}
		if (hit == null) {
			toast(context, "„$query“ – kein passender Sender gefunden")
		} else {
			val source = hit.source.takeIf { it != JELLYFIN }
			Timber.i("Sprachbefehl: „%s“ -> %s (%s)", query, hit.name, hit.source)
			if (TtReminders.switchChannel(source, hit.id)) toast(context, "▶ ${hit.name}")
			else Timber.w("Sprachbefehl: Watchify nicht im Vordergrund")
		}
		// danach in Ruhe auffrischen (neue/umbenannte Sender beim nächsten Mal)
		withContext(Dispatchers.IO) { refresh(context, api, listOf(JELLYFIN, "m3u"), force = false) }
	}

	private suspend fun find(context: Context, api: ApiClient, query: String): Entry? {
		load(context)
		// beim allerersten Mal (noch nichts gemerkt) Jellyfin und eigene TV-Listen gleich laden
		refresh(context, api, listOf(JELLYFIN, "m3u").filter { entries(it) == null }, force = true)

		best(query, listOf(JELLYFIN), STRONG)?.let { return it }
		best(query, listOf(JELLYFIN, "m3u"), STRONG)?.let { return it }

		// Kostenlose Angebote erst, wenn bei den eigenen Sendern nichts eindeutig passt
		val fast = listOf("pluto", "samsung", "rakuten")
		withTimeoutOrNull(FAST_TIMEOUT_MS) { refresh(context, api, fast.filter { entries(it) == null }, force = true) }
		return best(query, listOf(JELLYFIN, "m3u") + fast, 1)
	}

	/** Vorbereitete Vergleichskandidaten je Quelle (Namen nur einmal aufbereiten). */
	private val candidates = HashMap<String, List<TtVoice.Candidate>>()

	private fun candidatesOf(source: String): List<TtVoice.Candidate> = synchronized(this) {
		candidates.getOrPut(source) {
			index?.get(source)?.second.orEmpty().map { e ->
				TtVoice.Candidate(listOfNotNull(e.number, e.name).joinToString("  "), e.name, e.number, e)
			}
		}
	}

	private fun best(query: String, sources: List<String>, minScore: Int): Entry? =
		TtVoice.best(query, sources.flatMap { candidatesOf(it) }, minScore)?.value as? Entry

	// ---------- gemerkte Senderlisten ----------

	private fun entries(source: String): List<Entry>? = synchronized(this) { index?.get(source)?.second }

	private suspend fun refresh(context: Context, api: ApiClient, sources: List<String>, force: Boolean) {
		for (source in sources) {
			val at = synchronized(this) { index?.get(source)?.first } ?: 0L
			if (!force && System.currentTimeMillis() - at < REFRESH_MS) continue
			val fresh = runCatching {
				if (source == JELLYFIN) {
					// ohne laufende Sendung, Bilder und Nutzerdaten – nur Namen, Nummern, IDs
					api.liveTvApi.getLiveTvChannels(enableImages = false, enableUserData = false, addCurrentProgram = false)
						.content.items.map { Entry(JELLYFIN, it.id.toString(), it.name.orEmpty(), it.channelNumber) }
				} else {
					TtFavorites.init(context)
					TtFavorites.channels(source)?.map { Entry(source, it.id, it.name, null) }
				}
			}.onFailure { Timber.w(it, "Sprachbefehl: Senderliste %s", source) }.getOrNull()
			if (fresh != null) put(source, fresh)
		}
	}

	private fun put(source: String, list: List<Entry>) {
		val ctx = appContext ?: return
		load(ctx)
		val json = synchronized(this) {
			index!![source] = System.currentTimeMillis() to list
			candidates.remove(source)
			JSONObject().apply {
				index!!.forEach { (src, pair) ->
					put(src, JSONObject().put("at", pair.first).put("channels", JSONArray().apply {
						pair.second.forEach { e -> put(JSONObject().put("id", e.id).put("name", e.name).put("number", e.number ?: "")) }
					}))
				}
			}.toString()
		}
		runCatching { File(ctx.filesDir, INDEX_FILE).writeText(json) }.onFailure { Timber.w(it, "Sprachbefehl: Senderliste speichern") }
	}

	private fun load(context: Context) = synchronized(this) {
		appContext = context.applicationContext
		if (index != null) return@synchronized
		index = HashMap()
		runCatching {
			val root = JSONObject(File(context.filesDir, INDEX_FILE).readText())
			root.keys().forEach { src ->
				val o = root.getJSONObject(src)
				val arr = o.getJSONArray("channels")
				index!![src] = o.getLong("at") to (0 until arr.length()).map { i ->
					val c = arr.getJSONObject(i)
					Entry(src, c.getString("id"), c.getString("name"), c.optString("number").ifEmpty { null })
				}
			}
		}
	}

	private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
}
