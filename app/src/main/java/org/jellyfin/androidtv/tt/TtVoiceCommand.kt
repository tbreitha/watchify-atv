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
import timber.log.Timber

/**
 * Tuner-Tags: Sprachbefehle von außen (Alexa-Skill „Watchify“) über den Jellyfin-Server.
 *
 * Der Skill-Dienst schickt an die Sitzung des Fernsehers einen Befehl „SendString“ mit dem Text
 * `watchify:sender:<Name>`. Gesucht wird wie bei der Sprachsuche in Android Auto: Jellyfin-Sender und eigene
 * TV-Listen zuerst, dann Pluto TV, Samsung TV Plus und Rakuten TV.
 */
object TtVoiceCommand {
	const val PREFIX = "watchify:"
	private const val STRONG = 70
	private const val FAST_TIMEOUT_MS = 15_000L

	/** true = Befehl für Watchify (wird hier erledigt, kein Hinweis-Toast). */
	fun handle(context: Context, api: ApiClient, text: String?): Boolean {
		if (text == null || !text.startsWith(PREFIX)) return false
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

	private suspend fun switch(context: Context, api: ApiClient, query: String) {
		val hit = withContext(Dispatchers.IO) { find(context, api, query) }
		if (hit == null) {
			toast(context, "„$query“ – kein passender Sender gefunden")
			return
		}
		val (source, id, name) = hit
		Timber.i("Sprachbefehl: „%s“ -> %s (%s)", query, name, source ?: "Jellyfin")
		if (TtReminders.switchChannel(source, id)) toast(context, "▶ $name")
		else Timber.w("Sprachbefehl: Watchify nicht im Vordergrund")
	}

	/** (Quelle oder null für Jellyfin, Sender-ID, Name) des besten Treffers. */
	private suspend fun find(context: Context, api: ApiClient, query: String): Triple<String?, String, String>? {
		TtFavorites.init(context)
		val jellyfin = runCatching {
			api.liveTvApi.getLiveTvChannels(enableImages = false, enableUserData = false).content.items
		}.onFailure { Timber.w(it, "Sprachbefehl: Jellyfin-Sender") }.getOrDefault(emptyList())
		val near = jellyfin.map { c ->
			TtVoice.Candidate(listOfNotNull(c.channelNumber, c.name).joinToString("  "), c.name.orEmpty(), c.channelNumber,
				Triple<String?, String, String>(null, c.id.toString(), c.name.orEmpty()))
		} + fast(listOf("m3u"))

		@Suppress("UNCHECKED_CAST")
		TtVoice.best(query, near, STRONG)?.let { return it.value as Triple<String?, String, String> }

		// Kostenlose Angebote erst, wenn bei den eigenen Sendern nichts eindeutig passt (Laden dauert)
		val all = near + (withTimeoutOrNull(FAST_TIMEOUT_MS) { fast(listOf("pluto", "samsung", "rakuten")) } ?: emptyList())
		@Suppress("UNCHECKED_CAST")
		return TtVoice.best(query, all)?.value as? Triple<String?, String, String>
	}

	private suspend fun fast(sources: List<String>): List<TtVoice.Candidate> = sources.flatMap { source ->
		runCatching { TtFavorites.channels(source) }.getOrNull().orEmpty().map { c ->
			TtVoice.Candidate(c.name, c.name, null, Triple<String?, String, String>(source, c.id, c.name))
		}
	}

	private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
}
