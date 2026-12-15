package org.jellyfin.androidtv.tt

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.base.JellyfinTheme
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.base.button.ButtonDefaults
import org.jellyfin.androidtv.ui.shared.toolbar.Toolbar
import org.jellyfin.androidtv.ui.shared.toolbar.ToolbarClock
import org.jellyfin.androidtv.ui.startup.StartupActivity

/**
 * Tuner-Tags: Live TV ohne Jellyfin-Server – Pluto TV, Samsung TV Plus, Rakuten TV und eigene TV-Listen (M3U).
 * Startet automatisch, wenn kein Server eingetragen ist oder der eingetragene Server nicht antwortet.
 * „Jellyfin-Server eintragen“ bzw. „Erneut verbinden“ führt zur Anmeldung; ein eingetragener Server wird beim
 * nächsten Start wieder benutzt.
 */
class TtFreeTvActivity : FragmentActivity() {
	companion object {
		/** Grund des Starts: kein Server eingetragen (false) oder Server nicht erreichbar (true). */
		const val EXTRA_UNREACHABLE = "tt_unreachable"
		const val EXTRA_SERVER_NAME = "tt_server_name"

		fun start(context: Context, unreachable: Boolean, serverName: String? = null) {
			context.startActivity(
				Intent(context, TtFreeTvActivity::class.java)
					.putExtra(EXTRA_UNREACHABLE, unreachable)
					.putExtra(EXTRA_SERVER_NAME, serverName)
					.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
			)
		}
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		val unreachable = intent.getBooleanExtra(EXTRA_UNREACHABLE, false)
		val serverName = intent.getStringExtra(EXTRA_SERVER_NAME)
		// Server eingetragen, aber nicht erreichbar: einmal kurz sagen, warum es ohne Server weitergeht
		if (unreachable && savedInstanceState == null) android.widget.Toast.makeText(
			this, getString(R.string.tt_free_unreachable, serverName ?: "Jellyfin"), android.widget.Toast.LENGTH_LONG,
		).show()
		setContent {
			JellyfinTheme {
				Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF0B1220), Color(0xFF111827))))) {
					FreeTvContent(unreachable, serverName, onJellyfin = ::openJellyfin)
				}
			}
		}
	}

	/** Zur Anmeldung: mit eingetragenem Server erneut verbinden, sonst Server eintragen. */
	private fun openJellyfin() {
		startActivity(
			Intent(this, StartupActivity::class.java)
				.putExtra(StartupActivity.EXTRA_TT_WITH_SERVER, true)
				.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
		)
		finish()
	}
}

private enum class FreeTab { M3U, FAV, PLUTO, SAMSUNG, RAKUTEN }

@Composable
private fun FreeTvContent(unreachable: Boolean, serverName: String?, onJellyfin: () -> Unit) {
	var tab by rememberSaveable { mutableStateOf(FreeTab.M3U) }
	// Umschalt-Timer für ein anderes Angebot: dessen Reiter öffnen (der Bildschirm spielt den Sender dann ab)
	androidx.compose.runtime.DisposableEffect(Unit) {
		val handler: (String) -> Boolean = { source ->
			when (source) {
				"m3u" -> FreeTab.M3U
				"pluto" -> FreeTab.PLUTO
				"samsung" -> FreeTab.SAMSUNG
				"rakuten" -> FreeTab.RAKUTEN
				else -> null
			}?.let { tab = it; true } ?: false
		}
		TtReminders.freeTvTabHandler = handler
		onDispose { if (TtReminders.freeTvTabHandler === handler) TtReminders.freeTvTabHandler = null }
	}
	val toolbar: @Composable () -> Unit = {
		FreeTvToolbar(tab, { tab = it }, unreachable, serverName, onJellyfin)
	}
	key(tab) {
		when (tab) {
			FreeTab.PLUTO -> PlutoScreen(TtPluto, toolbar)
			FreeTab.SAMSUNG -> PlutoScreen(TtSamsungTv, toolbar)
			FreeTab.RAKUTEN -> PlutoScreen(TtRakutenTv, toolbar)
			FreeTab.M3U -> TtM3uScreen(toolbar)
			FreeTab.FAV -> PlutoScreen(TtFavoritesTv, toolbar)
		}
	}
}

/** Obere Leiste ohne Server (gleicher Aufbau wie die Hauptleiste): Logo, Angebote, Anmeldung + Uhr. */
@Composable
private fun FreeTvToolbar(tab: FreeTab, onTab: (FreeTab) -> Unit, unreachable: Boolean, serverName: String?, onJellyfin: () -> Unit) {
	val active = ButtonDefaults.colors(
		containerColor = JellyfinTheme.colorScheme.buttonActive,
		contentColor = JellyfinTheme.colorScheme.onButtonActive,
	)
	Toolbar(
		center = {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				// Reihenfolge/Sichtbarkeit wie in der Hauptleiste (Einstellungen → „Obere Leiste“, OK lang = verschieben)
				val context = androidx.compose.ui.platform.LocalContext.current
				androidx.compose.runtime.remember { TtBarOrder.init(context) }
				val bar by TtBarOrder.state.collectAsState()
				val tabs = mapOf(
					TtBarOrder.M3U to (TtM3uTv to FreeTab.M3U),
					TtBarOrder.FAVORITES to (TtFavoritesTv to FreeTab.FAV),
					TtBarOrder.PLUTO to (TtPluto to FreeTab.PLUTO),
					TtBarOrder.SAMSUNG to (TtSamsungTv to FreeTab.SAMSUNG),
					TtBarOrder.RAKUTEN to (TtRakutenTv to FreeTab.RAKUTEN),
				)
				// alle ausgeblendet: TV-Listen trotzdem zeigen (sonst wäre ohne Server nichts erreichbar)
				val visible = bar.visible(tabs.keys).ifEmpty { listOf(TtBarOrder.M3U) }
				var moving by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
				visible.forEach { k ->
					androidx.compose.runtime.key(k) {
						val (provider, t) = tabs.getValue(k)
						FreeTvButton(provider, tab == t, active, TtBarMove(moving == k, { moving = k }, { TtBarOrder.move(k, it, visible) }, { moving = null })) { onTab(t) }
					}
				}
			}
		},
		end = {
			Row(verticalAlignment = Alignment.CenterVertically) {
				// Anmeldung (Name des Knopfs erscheint beim Markieren)
				TtBarButton(false, active, stringResource(if (unreachable) R.string.tt_free_reconnect else R.string.tt_free_add_server), onJellyfin) {
					TtBarTile(R.drawable.ic_jellyfin, BAR_HOME)
				}
				Spacer(Modifier.width(12.dp))
				ToolbarClock()
			}
		},
	)
}
