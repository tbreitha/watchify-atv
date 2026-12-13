package org.jellyfin.androidtv.tt

import androidx.compose.foundation.layout.Column

import android.app.AlertDialog
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.key
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.base.button.Button
import org.jellyfin.androidtv.ui.base.button.ButtonColors
import org.jellyfin.androidtv.ui.base.button.ButtonDefaults
import org.jellyfin.androidtv.ui.navigation.Destinations
import org.jellyfin.androidtv.ui.navigation.NavigationRepository
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbarActiveButton
import org.jellyfin.sdk.api.client.ApiClient
import org.koin.compose.koinInject

/**
 * Knöpfe der Tuner-Tags-Variante in der oberen Leiste: Live TV (Guide), Multiview, Pluto TV, Samsung TV Plus, Rakuten TV.
 * Multiview nur, wenn es mehr als eine Senderliste gibt; die kostenlosen Angebote immer.
 */
@Composable
fun TtToolbarButtons(
	activeButton: MainToolbarActiveButton,
	activeButtonColors: ButtonColors,
) {
	val api = koinInject<ApiClient>()
	val navigationRepository = koinInject<NavigationRepository>()
	val channelLists = koinInject<ChannelLists>()
	val activity = LocalActivity.current
	val selected by channelLists.selected.collectAsState()
	var tags by remember { mutableStateOf<List<String>>(emptyList()) }

	LaunchedEffect(api) {
		tags = channelLists.loadTags(api)
		// gewählte Liste gibt es nicht mehr (Tuner geändert, Benutzer eingeschränkt) -> alle Sender
		if (selected.isNotBlank() && tags.none { it.equals(selected, ignoreCase = true) }) channelLists.select("")
	}

	// Reihenfolge und Sichtbarkeit wählt der Nutzer (Einstellungen → „Obere Leiste“ oder OK lang auf einem Knopf)
	val context = LocalContext.current
	remember { TtBarOrder.init(context) }
	val bar by TtBarOrder.state.collectAsState()
	// Multiview nur, wenn es mehr als eine Senderliste gibt
	val present = if (tags.size > 1) TtBarOrder.DEFAULT else TtBarOrder.DEFAULT - TtBarOrder.MULTIVIEW
	val visible = bar.visible(present)
	var moving by remember { mutableStateOf<String?>(null) }

	// beim App-Start bekommt der erste Knopf (Standard: TV-Listen) den Fokus
	val startFocus = remember { FocusRequester() }
	val first = visible.firstOrNull { it != TtBarOrder.LIVE && it != TtBarOrder.MULTIVIEW } ?: visible.firstOrNull()

	visible.forEach { k ->
		key(k) {
			val mod = if (k == first) Modifier.focusRequester(startFocus) else Modifier
			val move = TtBarMove(
				moving = moving == k,
				onLongOk = { moving = k },
				onMove = { step -> TtBarOrder.move(k, step, visible) },
				onDrop = { moving = null },
			)
			when (k) {
				TtBarOrder.LIVE -> TtBarButton(activeButton == MainToolbarActiveButton.LiveTv, activeButtonColors, stringResource(R.string.tt_live_tv),
					{ navigationRepository.navigate(Destinations.ttChannels()) }, mod, move) { TtBarTile(R.drawable.ic_tt_bar_tv, BAR_LIVE_TV) }
				TtBarOrder.MULTIVIEW -> TtBarButton(activeButton == MainToolbarActiveButton.Multiview, activeButtonColors, stringResource(R.string.tt_multiview),
					{ navigationRepository.navigate(Destinations.multiview) }, mod, move) { TtBarTile(R.drawable.ic_tt_bar_grid_view, BAR_MULTIVIEW) }
				// eigene TV-Listen (M3U, reiner IPTV-Player)
				TtBarOrder.M3U -> FastButton(TtM3uTv, MainToolbarActiveButton.M3u, activeButton, activeButtonColors, mod, move) { navigationRepository.navigate(Destinations.m3u) }
				// Favoriten und zuletzt gesehene Sender aus allen Angeboten
				TtBarOrder.FAVORITES -> FastButton(TtFavoritesTv, MainToolbarActiveButton.Favorites, activeButton, activeButtonColors, mod, move) { navigationRepository.navigate(Destinations.favorites) }
				// kostenlose Senderangebote (direkt vom Anbieter, ohne Jellyfin-Server); Original-Logo auf Markenfarbe
				TtBarOrder.PLUTO -> FastButton(TtPluto, MainToolbarActiveButton.Pluto, activeButton, activeButtonColors, mod, move) { navigationRepository.navigate(Destinations.pluto) }
				TtBarOrder.SAMSUNG -> FastButton(TtSamsungTv, MainToolbarActiveButton.Samsung, activeButton, activeButtonColors, mod, move) { navigationRepository.navigate(Destinations.samsung) }
				TtBarOrder.RAKUTEN -> FastButton(TtRakutenTv, MainToolbarActiveButton.Rakuten, activeButton, activeButtonColors, mod, move) { navigationRepository.navigate(Destinations.rakuten) }
			}
		}
	}

	if (first != null && activeButton == MainToolbarActiveButton.Home && TtStartFocus.pending) LaunchedEffect(Unit) {
		// die Leanback-Reihen der Startseite holen sich beim Laden den Fokus selbst – kurz nachfassen
		repeat(8) {
			runCatching { startFocus.requestFocus() }
			delay(250)
		}
		TtStartFocus.pending = false
	}
}

/** Verschieben in der Leiste: OK lang hebt den Knopf an, ◀ ▶ verschiebt, OK/Zurück legt ab. */
class TtBarMove(
	val moving: Boolean,
	val onLongOk: () -> Unit,
	val onMove: (Int) -> Unit,
	val onDrop: () -> Unit,
)

/** Knopf eines Angebots in der Leiste ohne Jellyfin-Server ([TtFreeTvActivity]). */
@Composable
fun FreeTvButton(provider: TtFastProvider, active: Boolean, activeButtonColors: ButtonColors, move: TtBarMove? = null, open: () -> Unit) {
	TtBarButton(active, activeButtonColors, provider.title, open, Modifier, move) {
		Box(Modifier.size(TILE_W, TILE_H).background(provider.logoBackground, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
			Image(painterResource(provider.barLogo), null, modifier = Modifier.height(provider.barLogoHeight.dp).width(provider.barLogoWidth.dp))
		}
	}
}

@Composable
private fun FastButton(
	provider: TtFastProvider,
	button: MainToolbarActiveButton,
	activeButton: MainToolbarActiveButton,
	activeButtonColors: ButtonColors,
	modifier: Modifier = Modifier,
	move: TtBarMove? = null,
	open: () -> Unit,
) {
	TtBarButton(activeButton == button, activeButtonColors, provider.title, open, modifier, move) {
		Box(Modifier.size(TILE_W, TILE_H).background(provider.logoBackground, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
			Image(painterResource(provider.barLogo), null, modifier = Modifier.height(provider.barLogoHeight.dp).width(provider.barLogoWidth.dp))
		}
	}
}

/**
 * Knopf der oberen Leiste: nur Symbol bzw. Logo – der Name erscheint erst, wenn der Knopf markiert ist (so passen alle
 * Knöpfe in die Leiste). Schmaler Rand, solange nur das Symbol zu sehen ist.
 */
@Composable
fun TtBarButton(
	active: Boolean,
	activeButtonColors: ButtonColors,
	title: String,
	open: () -> Unit,
	modifier: Modifier = Modifier,
	move: TtBarMove? = null,
	icon: @Composable () -> Unit,
) {
	var focused by remember { mutableStateOf(false) }
	var longOk by remember { mutableStateOf(false) }
	val moving = move?.moving == true
	Button(
		onClick = { if (!active && !moving) open() },
		// ohne Markierung kein grauer Rand um die Kachel – nur die Kachel selbst; markiert wie gewohnt mit Namen
		colors = ButtonDefaults.colors(containerColor = Color.Transparent),
		modifier = modifier
			.onFocusChanged {
				focused = it.hasFocus || it.isFocused
				if (!focused && moving) move?.onDrop?.invoke()
			}
			.onPreviewKeyEvent { e -> move != null && barMoveKey(e, move, longOk) { longOk = it } },
		// Leiste ist höchstens ~41 dp hoch: kein senkrechter Innenabstand, oben und unten je 4 dp (unten für den Strich)
		contentPadding = PaddingValues(horizontal = if (focused) 12.dp else 0.dp, vertical = 0.dp),
		// ohne Markierung Form der Kachel (runde Pille würde ihre Ecken anschneiden)
		shape = if (focused) ButtonDefaults.Shape else RoundedCornerShape(6.dp),
		content = {
			Row(verticalAlignment = Alignment.CenterVertically) {
				// gerade offenes Angebot: schmaler oranger Strich unter der Kachel
				// oben gleich viel Platz wie unten (Abstand + Strich), damit die Kachel im grauen Kasten mittig sitzt
				Column(horizontalAlignment = Alignment.CenterHorizontally) {
					Spacer(Modifier.height(4.dp))
					icon()
					Spacer(Modifier.height(1.dp))
					Box(Modifier.width(TILE_W - 16.dp).height(3.dp).background(if (active) AKTIV else Color.Transparent, RoundedCornerShape(2.dp)))
				}
				if (focused || moving) {
					Spacer(Modifier.width(8.dp))
					Text(if (moving) "◀ $title ▶" else title)
				}
			}
		},
	)
}

/** Tasten zum Verschieben eines Knopfs; true = Taste verbraucht. */
private fun barMoveKey(e: KeyEvent, move: TtBarMove, longOk: Boolean, setLongOk: (Boolean) -> Unit): Boolean {
	val code = e.nativeKeyEvent.keyCode
	val ok = code == android.view.KeyEvent.KEYCODE_DPAD_CENTER || code == android.view.KeyEvent.KEYCODE_ENTER ||
		code == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
	val down = e.type == KeyEventType.KeyDown
	// Loslassen nach dem langen Drücken nicht als Klick werten (und nicht gleich wieder ablegen)
	if (ok && longOk) {
		if (!down) setLongOk(false)
		return true
	}
	if (move.moving) {
		when (code) {
			android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) move.onMove(-1); return true }
			android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) move.onMove(1); return true }
			android.view.KeyEvent.KEYCODE_BACK, android.view.KeyEvent.KEYCODE_ESCAPE,
			android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> { if (!down) move.onDrop(); return true }
		}
		if (ok) {
			if (!down) move.onDrop()
			return true
		}
		return false
	}
	if (ok && down && e.nativeKeyEvent.repeatCount == 1) {
		setLongOk(true)
		move.onLongOk()
		return true
	}
	return false
}

/** Fokus beim App-Start einmal auf „TV-Listen“ (danach wieder wie gewohnt auf den Reihen der Startseite). */
object TtStartFocus {
	@Volatile var pending = true
}

/** Markierung des gerade offenen Angebots. */
private val AKTIV = Color(0xFFF97316)

/** Einheitliche Kachelgröße aller Knöpfe der Leiste (Symbole und Logos). */
private val TILE_W = 66.dp
private val TILE_H = 32.dp

/** Weißes Symbol auf farbiger Kachel (Startseite, Suche, Live TV, Multiview). */
@Composable
fun TtBarTile(icon: Int, colors: Pair<Color, Color>) {
	Box(
		Modifier
			.size(TILE_W, TILE_H)
			.background(Brush.linearGradient(listOf(colors.first, colors.second)), RoundedCornerShape(6.dp)),
		contentAlignment = Alignment.Center,
	) {
		Image(painterResource(icon), null, modifier = Modifier.size(22.dp), colorFilter = ColorFilter.tint(Color.White))
	}
}

// Farbverläufe der kleinen Symbol-Kacheln (wie die Kacheln der Android-Auto-Übersicht)
val BAR_HOME = Color(0xFF60A5FA) to Color(0xFF1D4ED8)
val BAR_SEARCH = Color(0xFF2DD4BF) to Color(0xFF047857)
val BAR_LIVE_TV = Color(0xFFFB923C) to Color(0xFFC2410C)
val BAR_MULTIVIEW = Color(0xFFAA5CC3) to Color(0xFF00A4DC)
