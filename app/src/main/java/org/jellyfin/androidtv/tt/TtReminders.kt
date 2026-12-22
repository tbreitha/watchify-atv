package org.jellyfin.androidtv.tt

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.browsing.MainActivity
import org.jellyfin.androidtv.util.PlaybackHelper
import org.jellyfin.sdk.model.api.BaseItemDto
import org.koin.java.KoinJavaComponent
import timber.log.Timber
import java.lang.ref.WeakReference
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/** Eine gemerkte Sendung. */
@Serializable
data class TtReminder(
	val programId: String,
	val channelId: String,
	val channelName: String,
	val name: String,
	/** Beginn in ms seit 1970. */
	val start: Long,
	/** Umschalt-Timer: zum Beginn selbst umschalten (statt nur zu erinnern). */
	val autoSwitch: Boolean = false,
	/** Angebot ohne Jellyfin („m3u“, „pluto“, …); null = Jellyfin-Sender. [channelId] ist dann die Sender-ID des Angebots. */
	val source: String? = null,
)

/**
 * Erinnerungen an kommende Sendungen ("Erinnern" in den Sendungsdetails).
 *
 * Gespeichert in SharedPreferences, vergangene werden verworfen. Geprüft wird mit einem Zeitgeber in der App,
 * solange sie im Vordergrund ist (kein AlarmManager): etwa 1 Minute vor Beginn erscheint ein Dialog
 * "<Sendung> beginnt gleich auf <Sender> – Umschalten?". Läuft die App zu diesem Zeitpunkt nicht im Vordergrund,
 * kommt die Erinnerung nach, sobald sie innerhalb von 5 Minuten nach Beginn wieder geöffnet wird.
 */
object TtReminders {
	private const val PREFS = "tt_reminders"
	private const val KEY = "list"
	private const val LEAD_MS = 60_000L
	private const val LATE_MS = 5 * 60_000L
	/** Umschalt-Timer: Hinweis mit Countdown so lange vor Beginn. */
	private const val TIMER_LEAD_MS = 10_000L

	private lateinit var app: Application
	private val json = Json { ignoreUnknownKeys = true }
	private var resumed: WeakReference<Activity>? = null
	private var loop: Job? = null
	private var dialogShowing = false

	/** Alle Erinnerungen (Compose-beobachtbar, damit die Sendungsdetails den Knopf umschalten). */
	var all by mutableStateOf<List<TtReminder>>(emptyList())
		private set

	/**
	 * Umschalten im laufenden Live-TV-Player (setzt der Player, solange er offen ist; true = umgeschaltet);
	 * sonst wird der Sender neu gestartet.
	 */
	@JvmStatic
	var switchHandler: ((UUID) -> Boolean)? = null

	/** Umschalten auf einen Sender ohne Jellyfin im gerade sichtbaren Senderbildschirm (Quelle, Sender-ID; true = erledigt). */
	var fastSwitchHandler: ((String, String) -> Boolean)? = null

	/** Ohne Server: Reiter des Angebots öffnen (Quelle; true = erledigt). */
	var freeTvTabHandler: ((String) -> Boolean)? = null

	/** Wartet auf den Senderbildschirm des Angebots: Quelle und Sender-ID, die dort gleich abgespielt werden sollen. */
	private var pendingFast: Pair<String, String>? = null

	/** Vom Senderbildschirm [source] beim Laden abzuholen: Sender-ID, die sofort abgespielt werden soll. */
	fun takePending(source: String): String? {
		val p = pendingFast ?: return null
		if (p.first != source) return null
		pendingFast = null
		return p.second
	}

	fun init(application: Application) {
		app = application
		all = load()
		application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
			override fun onActivityResumed(activity: Activity) {
				resumed = WeakReference(activity)
				check()
				// Startlink watchify://sender/… wartet auf die Startseite
				if (activity is MainActivity) TtVoiceCommand.runPending(activity)
			}

			override fun onActivityPaused(activity: Activity) {
				if (resumed?.get() === activity) resumed = null
			}

			override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
			override fun onActivityStarted(activity: Activity) = Unit
			override fun onActivityStopped(activity: Activity) = Unit
			override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
			override fun onActivityDestroyed(activity: Activity) = Unit
		})
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				loop?.cancel()
				loop = MainScope().launch {
					while (isActive) {
						check()
						delay(15_000)
					}
				}
			}

			override fun onStop(owner: LifecycleOwner) {
				loop?.cancel()
				loop = null
			}
		})
	}

	private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

	private fun load(): List<TtReminder> = runCatching {
		prefs().getString(KEY, null)?.let { json.decodeFromString<List<TtReminder>>(it) }
	}.getOrNull().orEmpty().filter { it.start + LATE_MS > System.currentTimeMillis() }

	private fun save(list: List<TtReminder>) {
		all = list
		prefs().edit().putString(KEY, json.encodeToString(list)).apply()
	}

	fun has(programId: UUID): Boolean = all.any { it.programId == programId.toString() && !it.autoSwitch }

	/** Gibt es einen Umschalt-Timer für die Sendung (Jellyfin-ID bzw. [fastId])? */
	fun hasTimer(programId: String): Boolean = all.any { it.programId == programId && it.autoSwitch }

	private fun LocalDateTime.millis() = atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

	/** Erinnerung für eine kommende Sendung an- bzw. abschalten; true = jetzt gesetzt. */
	fun toggle(program: BaseItemDto, channel: BaseItemDto): Boolean = toggleJellyfin(program, channel, autoSwitch = false)

	/** Umschalt-Timer für eine kommende Jellyfin-Sendung an- bzw. abschalten; true = jetzt gesetzt. */
	fun toggleTimer(program: BaseItemDto, channel: BaseItemDto): Boolean = toggleJellyfin(program, channel, autoSwitch = true)

	private fun toggleJellyfin(program: BaseItemDto, channel: BaseItemDto, autoSwitch: Boolean): Boolean {
		val id = program.id.toString()
		if (all.any { it.programId == id && it.autoSwitch == autoSwitch }) {
			save(all.filterNot { it.programId == id && it.autoSwitch == autoSwitch })
			return false
		}
		val start = program.startDate?.millis() ?: return false
		if (start <= System.currentTimeMillis()) return false
		save(
			(all + TtReminder(
				programId = id,
				channelId = (program.channelId ?: channel.id).toString(),
				channelName = channel.name ?: program.channelName.orEmpty(),
				name = program.name.orEmpty(),
				start = start,
				autoSwitch = autoSwitch,
			)).sortedBy { it.start }
		)
		return true
	}

	/** Quelle und Sender-ID eines Senders ohne Jellyfin (Favoriten-Bildschirm: ID ist schon „quelle|id“). */
	private fun fastKey(provider: TtFastProvider, channel: PlutoChannel): Pair<String, String>? =
		TtFavorites.keyOf(provider, channel.id)?.let { it.substringBefore('|') to it.substringAfter('|') }

	/** Kennung einer Sendung ohne Jellyfin (Quelle, Sender, Beginn). */
	fun fastId(provider: TtFastProvider, channel: PlutoChannel, p: PlutoProgramme): String? =
		fastKey(provider, channel)?.let { (src, id) -> "fast:$src|$id|${p.start}" }

	/** Umschalt-Timer für eine kommende Sendung ohne Jellyfin an- bzw. abschalten; true = jetzt gesetzt. */
	fun toggleFastTimer(provider: TtFastProvider, channel: PlutoChannel, p: PlutoProgramme): Boolean {
		val (src, id) = fastKey(provider, channel) ?: return false
		val key = "fast:$src|$id|${p.start}"
		if (hasTimer(key)) {
			save(all.filterNot { it.programId == key })
			return false
		}
		if (p.start <= System.currentTimeMillis()) return false
		save(
			(all + TtReminder(
				programId = key, channelId = id, channelName = channel.name, name = p.title, start = p.start,
				autoSwitch = true, source = src,
			)).sortedBy { it.start }
		)
		return true
	}

	/** Fällige Erinnerung bzw. fälligen Umschalt-Timer ausführen (einen nach dem anderen), abgelaufene verwerfen. */
	private fun check() {
		if (!::app.isInitialized || dialogShowing) return
		val now = System.currentTimeMillis()
		val fresh = all.filter { it.start + LATE_MS > now }
		if (fresh.size != all.size) save(fresh)
		val due = fresh.firstOrNull { it.start - (if (it.autoSwitch) TIMER_LEAD_MS else LEAD_MS) <= now } ?: return
		// Jellyfin-Sender nur in der Fernseh-Oberfläche, Angebote ohne Server auch im Bildschirm ohne Server
		val activity = resumed?.get() ?: return
		if (activity !is MainActivity && !(activity is TtFreeTvActivity && due.source != null)) return
		if (activity.isFinishing || activity.isDestroyed) return
		save(all.filterNot { it.programId == due.programId && it.autoSwitch == due.autoSwitch })
		if (due.autoSwitch) showTimer(activity, due) else show(activity, due)
	}

	/** Umschalt-Timer: Countdown bis zum Beginn, dann selbst umschalten (Abbrechen möglich); schon begonnen = sofort. */
	private fun showTimer(activity: Activity, r: TtReminder) {
		val secondsLeft = { ((r.start - System.currentTimeMillis() + 999) / 1000).toInt() }
		if (secondsLeft() <= 0) {
			android.widget.Toast.makeText(activity, activity.getString(R.string.tt_timer_switching, r.name, r.channelName), android.widget.Toast.LENGTH_LONG).show()
			switchTo(activity, r)
			MainScope().launch { delay(1500); check() }
			return
		}
		dialogShowing = true
		var done = false
		val dialog = AlertDialog.Builder(activity)
			.setTitle(R.string.tt_timer_title)
			.setMessage(activity.getString(R.string.tt_timer_message, r.name, r.channelName, secondsLeft()))
			.setPositiveButton(R.string.tt_timer_now) { _, _ -> if (!done) { done = true; switchTo(activity, r) } }
			.setNegativeButton(R.string.tt_timer_cancel) { _, _ -> done = true }
			.create()
		val countdown = MainScope().launch {
			while (isActive) {
				val left = secondsLeft()
				if (left <= 0) {
					if (!done) { done = true; dialog.dismiss(); switchTo(activity, r) }
					break
				}
				dialog.setMessage(activity.getString(R.string.tt_timer_message, r.name, r.channelName, left))
				delay(250)
			}
		}
		dialog.setOnDismissListener {
			countdown.cancel()
			dialogShowing = false
			MainScope().launch { delay(1500); check() }
		}
		dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus() }
		dialog.show()
	}

	private fun show(activity: Activity, r: TtReminder) {
		dialogShowing = true
		val dialog = AlertDialog.Builder(activity)
			.setTitle(R.string.tt_reminder_title)
			.setMessage(activity.getString(R.string.tt_reminder_message, r.name, r.channelName))
			.setPositiveButton(R.string.tt_reminder_switch) { _, _ -> switchTo(activity, r) }
			.setNegativeButton(R.string.tt_reminder_dismiss, null)
			.create()
		dialog.setOnDismissListener {
			dialogShowing = false
			// weitere fällige Erinnerungen gleich danach
			MainScope().launch { delay(500); check() }
		}
		dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus() }
		dialog.show()
	}

	private fun switchTo(activity: Activity, r: TtReminder) = switchChannel(activity, r.source, r.channelId)

	/**
	 * Sprachbefehl (Alexa): auf einen Sender umschalten – Jellyfin-Sender ([source] = null, [channelId] = Item-ID) oder
	 * Sender ohne Jellyfin ([source] = m3u/pluto/samsung/rakuten). false = Watchify ist gerade nicht im Vordergrund.
	 */
	fun switchChannel(source: String?, channelId: String): Boolean {
		val activity = resumed?.get() ?: return false
		switchChannel(activity, source, channelId)
		return true
	}

	private fun switchChannel(activity: Activity, source: String?, channelId: String) {
		source?.let { src -> switchFast(activity, src, channelId); return }
		val id = runCatching { UUID.fromString(channelId) }.getOrNull() ?: return
		runCatching { KoinJavaComponent.get<ChannelLists>(ChannelLists::class.java).lastChannelId = id.toString() }
		if (switchHandler?.invoke(id) != true) {
			try {
				KoinJavaComponent.get<PlaybackHelper>(PlaybackHelper::class.java).retrieveAndPlay(id, false, activity)
			} catch (e: Exception) {
				Timber.w(e, "Reminder: unable to start channel")
			}
		}
	}

	/** Sender ohne Jellyfin: im sichtbaren Senderbildschirm umschalten, sonst dessen Bildschirm öffnen und dort abspielen. */
	private fun switchFast(activity: Activity, source: String, channelId: String) {
		if (fastSwitchHandler?.invoke(source, channelId) == true) return
		pendingFast = source to channelId
		if (activity is TtFreeTvActivity) {
			freeTvTabHandler?.invoke(source)
			return
		}
		val destination = when (source) {
			"m3u" -> org.jellyfin.androidtv.ui.navigation.Destinations.m3u
			"pluto" -> org.jellyfin.androidtv.ui.navigation.Destinations.pluto
			"samsung" -> org.jellyfin.androidtv.ui.navigation.Destinations.samsung
			"rakuten" -> org.jellyfin.androidtv.ui.navigation.Destinations.rakuten
			else -> { pendingFast = null; return }
		}
		runCatching {
			KoinJavaComponent.get<org.jellyfin.androidtv.ui.navigation.NavigationRepository>(
				org.jellyfin.androidtv.ui.navigation.NavigationRepository::class.java
			).navigate(destination)
		}.onFailure { Timber.w(it, "Switch timer: unable to open $source") }
	}
}
