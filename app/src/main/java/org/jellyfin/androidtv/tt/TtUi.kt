package org.jellyfin.androidtv.tt

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.base.Text
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Gemeinsame Bausteine der Tuner-Tags-Oberflächen (Farben, Uhrzeit, Fortschritt, Restzeit, Tasten, Fokus). */

internal val Akzent = Color(0xFFF97316)
internal val Grau = Color(0xFF9CA3AF)
internal val Hell = Color(0xFFBFC5CE)
/** Markierung „Umschalt-Timer“ im Programm. */
internal val TimerFarbe = Color(0xFF38BDF8)

/** Balkenhintergrund: dezent über dem Bild bzw. dunkelgrau im Infokasten. */
internal val SpurHell = Color(0x33FFFFFF)
internal val SpurDunkel = Color(0xFF374151)

/** „HH:mm“ – für LocalDateTime (Jellyfin) und Instant (Pluto/M3U, in der Zeitzone des Geräts). */
internal val uhr: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

/** Datum unter der Uhr in den Infoleisten, z. B. „Donnerstag, 24. Dezember“ (Sprache des Geräts). */
private val datum: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.getDefault())

/** Aktuelle Uhrzeit mit Datum darunter, rechtsbündig – oben rechts in den Infoleisten der Player. */
@Composable
internal fun TtUhr(modifier: Modifier = Modifier) {
	var jetzt by remember { mutableStateOf(LocalDateTime.now()) }
	LaunchedEffect(Unit) {
		while (true) {
			jetzt = LocalDateTime.now()
			// bis kurz nach dem nächsten Minutenwechsel warten
			delay(60_000L - System.currentTimeMillis() % 60_000L + 50)
		}
	}
	Column(modifier, horizontalAlignment = Alignment.End) {
		Text(jetzt.format(uhr), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
		Text(jetzt.format(datum), color = Grau, fontSize = 14.sp, maxLines = 1)
	}
}

/** OK-Taste der Fernbedienung (Mitte, Enter, Ziffernblock-Enter). */
internal fun isOk(code: Int) =
	code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER

/** Seitenweise blättern: Kanal + / Bild ab = vorwärts (+1), Kanal − / Bild auf = zurück (−1), sonst null. */
internal fun pageStep(code: Int): Int? = when (code) {
	KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_DOWN -> 1
	KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_UP -> -1
	else -> null
}

/**
 * Fokus setzen, sobald das Ziel aufgebaut ist: bis zu 20 Frames lang versuchen (Listen und Spalten entstehen
 * erst nach dem nächsten Frame). true = Fokus sitzt.
 */
internal suspend fun FocusRequester.requestFocusSoon(): Boolean {
	repeat(20) {
		withFrameNanos { }
		val r = runCatching { requestFocus() }
		if (r.isSuccess && r.getOrNull() != false) return true
	}
	return false
}

/** Anteil der abgelaufenen Sendezeit (0..1). */
internal fun anteil(start: LocalDateTime?, end: LocalDateTime?): Float {
	if (start == null || end == null) return 0f
	val total = Duration.between(start, end).seconds.coerceAtLeast(1)
	return (Duration.between(start, LocalDateTime.now()).seconds.toFloat() / total).coerceIn(0f, 1f)
}

internal fun anteil(startMs: Long, stopMs: Long, nowMs: Long): Float =
	((nowMs - startMs).toFloat() / (stopMs - startMs).coerceAtLeast(1)).coerceIn(0f, 1f)

/** Fortschrittsbalken der laufenden Sendung (orange auf [spur]). */
@Composable
internal fun Fortschritt(anteil: Float, modifier: Modifier = Modifier, hoehe: Dp = 3.dp, spur: Color = SpurHell) {
	Box(modifier.height(hoehe).background(spur, RoundedCornerShape(2.dp))) {
		Box(Modifier.fillMaxWidth(anteil).height(hoehe).background(Akzent, RoundedCornerShape(2.dp)))
	}
}

/** Restzeit „noch 37 Min.“ bzw. „noch 1:05 Std.“. */
@Composable
internal fun restzeit(minuten: Long): String {
	val min = minuten.coerceAtLeast(0).toInt()
	return if (min < 60) stringResource(R.string.tt_pluto_remaining_min, min)
	else stringResource(R.string.tt_pluto_remaining_hours, min / 60, min % 60)
}

/**
 * Zuletzt geladene Senderlisten im Speicher (solange die App läuft): Beim erneuten Öffnen eines Bildschirms
 * stehen die Sender sofort da, frische Daten kommen im Hintergrund.
 */
internal object TtListenSpeicher {
	val angebote = java.util.concurrent.ConcurrentHashMap<TtFastProvider, List<PlutoChannel>>()
	/** Live TV: gehört zum angemeldeten Konto [liveKonto] (Server + Zugangsschlüssel), sonst nicht verwenden. */
	@Volatile var liveKonto: String? = null
	@Volatile var liveSender: List<org.jellyfin.sdk.model.api.BaseItemDto>? = null
	@Volatile var liveNaechste: Map<java.util.UUID, Naechste> = emptyMap()
}
