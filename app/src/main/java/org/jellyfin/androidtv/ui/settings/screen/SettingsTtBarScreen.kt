package org.jellyfin.androidtv.ui.settings.screen

import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.tt.BAR_LIVE_TV
import org.jellyfin.androidtv.tt.BAR_MULTIVIEW
import org.jellyfin.androidtv.tt.TtBarOrder
import org.jellyfin.androidtv.tt.TtBarTile
import org.jellyfin.androidtv.tt.TtFastProvider
import org.jellyfin.androidtv.tt.TtFavoritesTv
import org.jellyfin.androidtv.tt.TtM3uTv
import org.jellyfin.androidtv.tt.TtPluto
import org.jellyfin.androidtv.tt.TtRakutenTv
import org.jellyfin.androidtv.tt.TtSamsungTv
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.base.form.Checkbox
import org.jellyfin.androidtv.ui.base.list.ListButton
import org.jellyfin.androidtv.ui.base.list.ListSection
import org.jellyfin.androidtv.ui.navigation.focus.focusKey
import org.jellyfin.androidtv.ui.settings.composable.SettingsColumn

/**
 * Tuner-Tags: Knöpfe der oberen Leiste sortieren und ein-/ausblenden.
 * OK = ein/aus, OK lang (oder Menü-Taste) = anheben, dann ▲ ▼ verschieben, OK/Zurück = ablegen.
 */
@Composable
fun SettingsTtBarScreen() {
	val context = LocalContext.current
	remember { TtBarOrder.init(context) }
	val bar by TtBarOrder.state.collectAsState()
	var moving by remember { mutableStateOf<String?>(null) }

	SettingsColumn {
		item {
			ListSection(
				overlineContent = { Text(stringResource(R.string.settings).uppercase()) },
				headingContent = { Text(stringResource(R.string.tt_bar_settings)) },
				captionContent = { Text(stringResource(R.string.tt_bar_hint)) },
			)
		}

		items(bar.order, key = { it }) { key ->
			val hidden = key in bar.hidden
			val isMoving = moving == key
			var longOk by remember { mutableStateOf(false) }
			ListButton(
				leadingContent = { BarIcon(key) },
				headingContent = { Text(if (isMoving) "▲ ▼  ${TtBarOrder.title(context, key)}" else TtBarOrder.title(context, key)) },
				captionContent = {
					Text(
						when {
							isMoving -> stringResource(R.string.tt_bar_moving)
							hidden -> stringResource(R.string.tt_bar_hidden)
							key == TtBarOrder.MULTIVIEW -> stringResource(R.string.tt_bar_multiview_note)
							else -> stringResource(R.string.tt_bar_visible)
						},
					)
				},
				trailingContent = { Checkbox(checked = !hidden) },
				onClick = { if (moving == null) TtBarOrder.toggle(key) },
				modifier = Modifier
					.focusKey("tt_bar_$key")
					.onFocusChanged { if (!it.isFocused && !it.hasFocus && moving == key) moving = null }
					.onPreviewKeyEvent { e ->
						val code = e.nativeKeyEvent.keyCode
						val down = e.type == KeyEventType.KeyDown
						val ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
						when {
							// Loslassen nach langem Drücken: kein Klick (sonst würde der Knopf gleich ausgeblendet)
							ok && longOk -> {
								if (!down) longOk = false
								true
							}
							isMoving -> when (code) {
								KeyEvent.KEYCODE_DPAD_UP -> { if (down) TtBarOrder.move(key, -1); true }
								KeyEvent.KEYCODE_DPAD_DOWN -> { if (down) TtBarOrder.move(key, 1); true }
								KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_MENU,
								KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> { if (!down) moving = null; true }
								else -> if (ok) { if (!down) moving = null; true } else false
							}
							ok && down && e.nativeKeyEvent.repeatCount == 1 -> {
								longOk = true
								moving = key
								true
							}
							code == KeyEvent.KEYCODE_MENU -> {
								if (!down) moving = key
								true
							}
							else -> false
						}
					},
			)
		}

		item {
			ListButton(
				headingContent = { Text(stringResource(R.string.tt_bar_reset)) },
				onClick = {
					moving = null
					TtBarOrder.reset()
				},
				modifier = Modifier.focusKey("tt_bar_reset"),
			)
		}
	}
}

@Composable
private fun BarIcon(key: String) {
	val provider: TtFastProvider? = when (key) {
		TtBarOrder.M3U -> TtM3uTv
		TtBarOrder.FAVORITES -> TtFavoritesTv
		TtBarOrder.PLUTO -> TtPluto
		TtBarOrder.SAMSUNG -> TtSamsungTv
		TtBarOrder.RAKUTEN -> TtRakutenTv
		else -> null
	}
	when {
		provider != null -> Box(
			Modifier.size(66.dp, 32.dp).background(provider.logoBackground, RoundedCornerShape(6.dp)),
			contentAlignment = Alignment.Center,
		) {
			Image(painterResource(provider.barLogo), null, modifier = Modifier.height(provider.barLogoHeight.dp).width(provider.barLogoWidth.dp))
		}
		key == TtBarOrder.MULTIVIEW -> TtBarTile(R.drawable.ic_tt_bar_grid_view, BAR_MULTIVIEW)
		else -> TtBarTile(R.drawable.ic_tt_bar_tv, BAR_LIVE_TV)
	}
}
