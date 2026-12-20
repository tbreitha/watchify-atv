package org.jellyfin.androidtv.ui.settings.screen.library

import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.base.Icon
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.base.form.Checkbox
import org.jellyfin.androidtv.ui.base.list.ListButton
import org.jellyfin.androidtv.ui.base.list.ListSection
import org.jellyfin.androidtv.ui.navigation.LocalRouter
import org.jellyfin.androidtv.ui.navigation.focus.focusKey
import org.jellyfin.androidtv.ui.settings.Routes
import org.jellyfin.androidtv.ui.settings.composable.SettingsColumn
import org.jellyfin.sdk.model.api.CollectionType
import org.koin.androidx.compose.koinViewModel
import java.util.UUID

/**
 * Bibliotheken. Tuner-Tags: Reihenfolge änderbar – OK lang (oder Menü) = anheben, ▲ ▼ verschieben,
 * OK/Zurück = ablegen; gespeichert wird am Server (gilt auch für die Startseite).
 */
@Composable
fun SettingsLibrariesScreen() {
	val router = LocalRouter.current
	val context = LocalContext.current
	val viewModel = koinViewModel<SettingsLibrariesScreenViewModel>()
	val userViews by viewModel.userViews.collectAsState()
	val folderLibraries by viewModel.folderLibraries.collectAsState()
	var moving by remember { mutableStateOf<UUID?>(null) }

	val drop = rememberUpdatedState {
		moving = null
		viewModel.saveOrder { ok ->
			if (ok != null) Toast.makeText(
				context,
				if (ok) R.string.tt_lib_order_saved else R.string.tt_lib_order_failed,
				Toast.LENGTH_SHORT,
			).show()
		}
	}
	// Bildschirm verlassen, während noch etwas angehoben ist: trotzdem speichern
	DisposableEffect(Unit) { onDispose { if (moving != null) drop.value() } }

	SettingsColumn {
		item {
			ListSection(
				overlineContent = { Text(stringResource(R.string.pref_customization).uppercase()) },
				headingContent = { Text(stringResource(R.string.pref_libraries)) },
				captionContent = { Text(stringResource(R.string.tt_lib_order_hint)) },
			)
		}

		items(userViews, key = { it.id }) { userView ->
			val allowGridView = viewModel.allowGridView(userView.collectionType)
			val displayPreferencesId = userView.displayPreferencesId
			val isLiveTv = userView.collectionType == CollectionType.LIVETV
			val isMusic = userView.collectionType == CollectionType.MUSIC
			val folders = userView.id in folderLibraries
			val canOpen = isLiveTv || (allowGridView && displayPreferencesId != null)
			val isMoving = moving == userView.id
			var longOk by remember { mutableStateOf(false) }
			val name = userView.name.orEmpty()

			ListButton(
				leadingContent = {
					Icon(painterResource(if (isLiveTv) R.drawable.ic_guide else R.drawable.ic_folder), contentDescription = null)
				},
				headingContent = { Text(if (isMoving) "▲ ▼  $name" else if (isMusic) "$name – ${stringResource(R.string.tt_folders_setting)}" else name) },
				captionContent = when {
					isMoving -> ({ Text(stringResource(R.string.tt_lib_order_moving)) })
					isMusic -> ({ Text(stringResource(if (folders) R.string.tt_folders_setting_on else R.string.tt_folders_setting_off)) })
					else -> null
				},
				trailingContent = if (isMusic && !isMoving) ({ Checkbox(checked = folders) }) else null,
				// nicht deaktivieren, sonst ließe sich die Bibliothek nicht fokussieren und damit nicht verschieben
				onClick = {
					if (moving != null) return@ListButton
					if (isMusic) viewModel.toggleFolders(userView.id) { ok ->
						if (!ok) Toast.makeText(context, R.string.tt_lib_order_failed, Toast.LENGTH_SHORT).show()
					}
					else if (isLiveTv) router.push(Routes.LIVETV_GUIDE_OPTIONS)
					else if (canOpen) router.push(
						Routes.LIBRARIES_DISPLAY,
						mapOf("itemId" to userView.id.toString(), "displayPreferencesId" to displayPreferencesId!!)
					)
				},
				modifier = Modifier
					.focusKey(if (isLiveTv) Routes.LIVETV_GUIDE_OPTIONS else "library_${userView.id}")
					.onFocusChanged { if (!it.isFocused && !it.hasFocus && moving == userView.id) drop.value() }
					.onPreviewKeyEvent { e ->
						val code = e.nativeKeyEvent.keyCode
						val down = e.type == KeyEventType.KeyDown
						val ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
						when {
							// Loslassen nach langem Drücken: kein Klick (sonst öffnen sich die Anzeigeoptionen)
							ok && longOk -> {
								if (!down) longOk = false
								true
							}
							isMoving -> when (code) {
								KeyEvent.KEYCODE_DPAD_UP -> { if (down) viewModel.move(userView.id, -1); true }
								KeyEvent.KEYCODE_DPAD_DOWN -> { if (down) viewModel.move(userView.id, 1); true }
								KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_MENU,
								KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> { if (!down) drop.value(); true }
								else -> if (ok) { if (!down) drop.value(); true } else false
							}
							ok && down && e.nativeKeyEvent.repeatCount == 1 -> {
								longOk = true
								moving = userView.id
								true
							}
							code == KeyEvent.KEYCODE_MENU -> {
								if (!down) moving = userView.id
								true
							}
							else -> false
						}
					},
			)
		}
	}
}
