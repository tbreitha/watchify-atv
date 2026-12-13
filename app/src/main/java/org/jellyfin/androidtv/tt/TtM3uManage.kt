package org.jellyfin.androidtv.tt

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import androidx.fragment.compose.content
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.jellyfin.androidtv.R
import org.json.JSONObject
import org.json.JSONArray
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.base.button.Button
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbar
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbarActiveButton
import java.io.BufferedInputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import kotlin.concurrent.thread

private val Akzent = Color(0xFFF97316)
private val Grau = Color(0xFF9CA3AF)

/** Tuner-Tags: TV-Listen (M3U) in der Hauptleiste (mit Jellyfin-Server). */
class M3uFragment : Fragment() {
	override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?) = content {
		TtM3uScreen(toolbar = { MainToolbar(MainToolbarActiveButton.M3u) })
	}
}

/**
 * Bildschirm der eigenen TV-Listen: ohne Liste gleich die Verwaltung (QR-Code für das Handy, Eintippen am TV),
 * sonst Kategorien/Sender wie bei Pluto TV mit „Listen verwalten“ unter den Kategorien.
 */
@Composable
fun TtM3uScreen(toolbar: @Composable () -> Unit) {
	val context = LocalContext.current
	remember { TtM3uTv.init(context) }
	val lists by TtM3uTv.lists.collectAsState()
	var manage by remember { mutableStateOf(false) }
	if (manage || lists.isEmpty()) {
		Column(Modifier.fillMaxSize()) {
			toolbar()
			TtM3uManage(lists, canClose = lists.isNotEmpty(), onClose = { manage = false })
		}
	} else {
		// geänderte Listen -> Bildschirm neu aufbauen (lädt neu)
		key(lists) { PlutoScreen(TtM3uTv, toolbar = toolbar, onManage = { manage = true }) }
	}
}

@Composable
private fun TtM3uManage(lists: List<TtM3uList>, canClose: Boolean, onClose: () -> Unit) {
	val context = LocalContext.current
	val web = remember { TtM3uWebEdit(context.applicationContext) }
	var address by remember { mutableStateOf<String?>(null) }
	DisposableEffect(web) {
		address = web.start()
		onDispose { web.stop() }
	}
	val qr = remember(address) { address?.let { qrCode(it, 520) } }
	BackHandler(enabled = canClose) { onClose() }

	val first = remember { FocusRequester() }
	LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

	Row(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, bottom = 24.dp, top = 8.dp)) {
		Column(Modifier.weight(1f).fillMaxSize()) {
			Text(stringResource(R.string.tt_m3u_manage), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
			Spacer(Modifier.height(4.dp))
			Text(stringResource(R.string.tt_m3u_manage_hint), color = Grau, fontSize = 14.sp)
			Spacer(Modifier.height(12.dp))
			Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				Button(onClick = { typeList(context) }, modifier = Modifier.focusRequester(first)) { Text(stringResource(R.string.tt_m3u_type)) }
				if (canClose) Button(onClick = onClose) { Text(stringResource(R.string.tt_m3u_done)) }
			}
			Spacer(Modifier.height(12.dp))
			if (lists.isEmpty()) Text(stringResource(R.string.tt_m3u_empty), color = Grau, fontSize = 16.sp)
			LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
				itemsIndexed(lists) { index, list ->
					var focused by remember { mutableStateOf(false) }
					Row(
						Modifier
							.fillMaxWidth()
							.onFocusChanged { focused = it.isFocused }
							.onPreviewKeyEvent { e ->
								val code = e.nativeKeyEvent.keyCode
								if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
									if (e.type == KeyEventType.KeyUp) editList(context, list, index)
									true
								} else false
							}
							.background(if (focused) Color(0xFF374151) else Color(0xFF111827), RoundedCornerShape(10.dp))
							.border(if (focused) 2.dp else 0.dp, if (focused) Akzent else Color.Transparent, RoundedCornerShape(10.dp))
							.focusable()
							.padding(12.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Column(Modifier.weight(1f)) {
							Text(list.name, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
							Text(list.url, color = Grau, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
							Text(
								list.epg?.let { stringResource(R.string.tt_m3u_epg_own, it) } ?: stringResource(R.string.tt_m3u_epg_from_list),
								color = Grau, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
							)
						}
						if (focused) Text(stringResource(R.string.tt_m3u_edit_hint), color = Grau, fontSize = 13.sp)
					}
				}
			}
		}
		Spacer(Modifier.width(32.dp))
		// QR-Code: Eingabeseite am Handy (läuft auf dem Fernseher, nur im Heimnetz, solange diese Seite offen ist)
		Column(Modifier.width(300.dp), horizontalAlignment = Alignment.CenterHorizontally) {
			Text(stringResource(R.string.tt_m3u_qr_title), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
			Spacer(Modifier.height(10.dp))
			if (qr != null) {
				Box(Modifier.size(260.dp).background(Color.White, RoundedCornerShape(12.dp)).padding(10.dp)) {
					Image(qr, null, modifier = Modifier.fillMaxSize())
				}
				Spacer(Modifier.height(8.dp))
				Text(address.orEmpty(), color = Grau, fontSize = 13.sp)
			} else Text(stringResource(R.string.tt_m3u_qr_unavailable), color = Grau, fontSize = 14.sp)
		}
	}
}

private fun qrCode(text: String, size: Int): ImageBitmap {
	val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
	val pixels = IntArray(size * size) { i -> if (matrix[i % size, i / size]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
	return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** Neue Liste eintippen: Name, M3U-Adresse und (freiwillig) EPG-Adresse in drei eigenen Feldern. */
private fun typeList(context: Context) = listDialog(context, null, -1)

/**
 * Dialog zum Anlegen (list == null) oder Bearbeiten einer Liste. Drei Zeilen untereinander: Name, M3U-Adresse, EPG-Adresse.
 */
private fun listDialog(context: Context, list: TtM3uList?, index: Int) {
	val pad = (16 * context.resources.displayMetrics.density).toInt()
	val name = EditText(context).apply {
		hint = context.getString(R.string.tt_m3u_name_hint)
		setSingleLine()
		setText(list?.name.orEmpty())
	}
	val url = EditText(context).apply {
		hint = context.getString(R.string.tt_m3u_url_hint)
		setSingleLine()
		inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
		setText(list?.url.orEmpty())
	}
	val epg = epgField(context, list?.epg)
	val box = LinearLayout(context).apply {
		orientation = LinearLayout.VERTICAL
		setPadding(pad, pad / 2, pad, 0)
		// kleine Überschrift über jeder Zeile – der Hinweistext im Feld verschwindet, sobald etwas drinsteht
		fun label(res: Int) = addView(android.widget.TextView(context).apply {
			setText(res)
			textSize = 13f
			alpha = 0.7f
			setPadding(pad / 4, pad / 2, 0, 0)
		})
		label(R.string.tt_m3u_label_name)
		addView(name)
		label(R.string.tt_m3u_label_url)
		addView(url)
		label(R.string.tt_m3u_label_epg)
		addView(epg)
	}
	AlertDialog.Builder(context)
		.setTitle(if (list == null) context.getString(R.string.tt_m3u_type) else context.getString(R.string.tt_m3u_edit_title, list.name))
		.setView(box)
		.setPositiveButton(if (list == null) R.string.tt_m3u_add else R.string.tt_m3u_save) { _, _ ->
			saveList(context, if (list == null) null else index, name.text.toString(), url.text.toString(), epg.text.toString())
		}
		.setNegativeButton(android.R.string.cancel, null)
		.show()
	name.requestFocus()
}

/** Alle http(s)-Adressen eines Felds (getrennt durch Leerzeichen, Komma, Semikolon oder Zeilenumbruch). */
private fun addresses(text: String?): List<String> =
	text.orEmpty().split(Regex("[\\s,;|]+")).map { it.trim() }
		.filter { it.startsWith("http://", true) || it.startsWith("https://", true) }

/**
 * Liste anlegen (index == null) oder ändern. Name und EPG sind freiwillig; ohne Name steht der Rechnername der Adresse da.
 * Stehen im M3U-Feld versehentlich zwei Adressen und ist das EPG-Feld leer, wird die zweite als EPG-Adresse genommen.
 */
internal fun saveList(context: Context, index: Int?, name: String?, urlField: String?, epgField: String?) {
	val found = addresses(urlField)
	val url = found.firstOrNull() ?: return
	val epg = epgValue(epgField) ?: found.getOrNull(1)
	val title = name?.trim().orEmpty().ifBlank { url.substringAfter("://").substringBefore('/') }
	val list = TtM3uList(title, url, epg)
	if (index == null) TtM3uTv.add(context, list)
	else if (index in TtM3uTv.lists.value.indices) TtM3uTv.update(context, index, list)
}

/** Eingabefeld für die eigene EPG-Adresse (freiwillig). */
private fun epgField(context: Context, value: String?) = EditText(context).apply {
	hint = context.getString(R.string.tt_m3u_epg_hint)
	setSingleLine()
	inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
	setText(value.orEmpty())
}

/** Nur http(s)-Adressen gelten als eigene EPG-Adresse; leer = die aus der Liste. */
internal fun epgValue(text: String?): String? =
	text?.trim()?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }

/** OK auf eine Liste: bearbeiten (Name, M3U, EPG), nach oben/unten schieben oder löschen. */
private fun editList(context: Context, list: TtM3uList, index: Int) {
	val count = TtM3uTv.lists.value.size
	val actions = buildList<Pair<String, () -> Unit>> {
		add(context.getString(R.string.tt_m3u_edit) to { listDialog(context, list, index) })
		if (index > 0) add(context.getString(R.string.tt_m3u_move_up) to { TtM3uTv.move(context, index, -1) })
		if (index < count - 1) add(context.getString(R.string.tt_m3u_move_down) to { TtM3uTv.move(context, index, +1) })
		add(context.getString(R.string.tt_m3u_delete) to { confirmDelete(context, list, index) })
	}
	AlertDialog.Builder(context)
		.setTitle(list.name)
		.setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
		.setNegativeButton(android.R.string.cancel, null)
		.show()
}

private fun confirmDelete(context: Context, list: TtM3uList, index: Int) {
	AlertDialog.Builder(context)
		.setTitle(context.getString(R.string.tt_m3u_delete_title, list.name))
		.setPositiveButton(R.string.tt_m3u_delete) { _, _ -> TtM3uTv.remove(context, index) }
		.setNegativeButton(android.R.string.cancel, null)
		.show()
}

/**
 * Kleine Eingabeseite für das Handy: läuft auf dem Fernseher, nur solange die Verwaltung offen ist. Der Pfad enthält
 * ein Zufallswort (steht im QR-Code), damit nicht jedes Gerät im Netz die Listen ändern kann.
 */
private class TtM3uWebEdit(private val context: Context) {
	private var server: ServerSocket? = null
	private val token = buildString { val r = SecureRandom(); repeat(10) { append("abcdefghijkmnpqrstuvwxyz23456789"[r.nextInt(32)]) } }

	/** Startet die Seite; Adresse für den QR-Code oder null (kein Heimnetz). */
	fun start(): String? {
		val ip = localIp() ?: return null
		val socket = runCatching { ServerSocket(PORT) }.recoverCatching { ServerSocket(0) }.getOrNull() ?: return null
		server = socket
		thread(name = "tt-m3u-web", isDaemon = true) {
			while (!socket.isClosed) {
				val client = runCatching { socket.accept() }.getOrNull() ?: break
				thread(isDaemon = true) { runCatching { client.use { handle(it) } }.onFailure { Log.w(TAG, "Anfrage", it) } }
			}
		}
		return "http://$ip:${socket.localPort}/$token/"
	}

	fun stop() {
		runCatching { server?.close() }
		server = null
	}

	private fun handle(client: Socket) {
		client.soTimeout = 15_000
		val input = BufferedInputStream(client.getInputStream())
		val requestLine = readLine(input) ?: return
		var length = 0
		while (true) {
			val line = readLine(input) ?: break
			if (line.isEmpty()) break
			if (line.startsWith("Content-Length:", true)) length = line.substringAfter(':').trim().toIntOrNull()?.coerceIn(0, 512 * 1024) ?: 0
		}
		val body = ByteArray(length).also { var read = 0; while (read < length) { val n = input.read(it, read, length - read); if (n < 0) break; read += n } }
		val (method, path) = requestLine.split(' ').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
		val out = client.getOutputStream()
		if (!path.startsWith("/$token/")) {
			respond(out, "404 Not Found", "text/plain", "Nicht gefunden")
			return
		}
		val action = path.removePrefix("/$token/").substringBefore('?')
		if (method == "GET" && action == "export") {
			respond(out, "200 OK", "application/json; charset=utf-8", exportJson(), "Content-Disposition: attachment; filename=\"watchify-atv-tv-listen.json\"\r\n")
			return
		}
		if (method == "POST" && action == "import") {
			val form = String(body, Charsets.UTF_8).split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { decode(it[0]) to decode(it[1]) } }.toMap()
			val result = runCatching { importJson(form["data"].orEmpty(), replace = form["mode"] == "replace") }.getOrNull()
			out.write("HTTP/1.1 303 See Other\r\nLocation: /$token/?import=${result ?: "fehler"}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
			return
		}
		if (method == "POST") {
			val form = String(body).split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { decode(it[0]) to decode(it[1]) } }.toMap()
			when (action) {
				"add" -> saveList(context, null, form["name"], form["url"], form["epg"])
				"edit" -> form["i"]?.toIntOrNull()?.let { saveList(context, it, form["name"], form["url"], form["epg"]) }
				"del" -> form["i"]?.toIntOrNull()?.let { TtM3uTv.remove(context, it) }
				"up" -> form["i"]?.toIntOrNull()?.let { TtM3uTv.move(context, it, -1) }
				"down" -> form["i"]?.toIntOrNull()?.let { TtM3uTv.move(context, it, +1) }
			}
			out.write("HTTP/1.1 303 See Other\r\nLocation: /$token/\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
			return
		}
		val notice = path.substringAfter("?import=", "").substringBefore('&').takeIf { path.contains("?import=") }
		respond(out, "200 OK", "text/html; charset=utf-8", page(notice))
	}

	/** Sicherung: alle TV-Listen und Favoriten als JSON. */
	private fun exportJson(): String {
		TtFavorites.init(context)
		val lists = JSONArray()
		TtM3uTv.lists.value.forEach { lists.put(JSONObject().put("name", it.name).put("url", it.url).put("epg", it.epg ?: "")) }
		return JSONObject()
			.put("app", "watchify-atv").put("format", 1)
			.put("lists", lists)
			.put("favorites", JSONArray(TtFavorites.favorites.value))
			.toString(2)
	}

	/** Sicherung einspielen; [replace] = vorhandene Listen/Favoriten ersetzen, sonst ergänzen. Ergebnis: Anzahl Listen. */
	private fun importJson(text: String, replace: Boolean): Int {
		TtFavorites.init(context)
		val json = JSONObject(text.trim())
		val array = json.getJSONArray("lists")
		val lists = (0 until array.length()).mapNotNull { i ->
			val o = array.optJSONObject(i) ?: return@mapNotNull null
			val url = o.optString("url").trim().takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return@mapNotNull null
			TtM3uList(o.optString("name").ifBlank { runCatching { java.net.URI(url).host }.getOrNull() ?: url }, url, o.optString("epg").trim().ifBlank { null })
		}
		val favorites = json.optJSONArray("favorites")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.contains('|') } }.orEmpty()
		if (replace) {
			TtM3uTv.replaceAll(context, lists)
			TtFavorites.replaceFavorites(favorites)
		} else {
			val known = TtM3uTv.lists.value.map { it.url }.toSet()
			TtM3uTv.replaceAll(context, TtM3uTv.lists.value + lists.filter { it.url !in known })
			TtFavorites.replaceFavorites(TtFavorites.favorites.value + favorites)
		}
		return lists.size
	}

	private fun page(notice: String? = null): String {
		val count = TtM3uTv.lists.value.size
		val rows = TtM3uTv.lists.value.mapIndexed { i, l ->
			"""<li><b>${esc(l.name)}</b><br><small>${esc(l.url)}</small><br><small>EPG: ${if (l.epg != null) esc(l.epg) else "aus der Liste"}</small>
			<details><summary>Bearbeiten</summary><form method="post" action="edit"><input type="hidden" name="i" value="$i">${fields(l)}<button>Speichern</button></form></details>
			<div class="row">${if (i > 0) """<form method="post" action="up"><input type="hidden" name="i" value="$i"><button class="del">▲ Nach oben</button></form>""" else ""}${if (i < count - 1) """<form method="post" action="down"><input type="hidden" name="i" value="$i"><button class="del">▼ Nach unten</button></form>""" else ""}<form method="post" action="del"><input type="hidden" name="i" value="$i"><button class="del">Löschen</button></form></div></li>"""
		}.joinToString("")
		return """<!doctype html><html lang="de"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Watchify ATV – TV-Listen</title><style>
body{font-family:system-ui,sans-serif;background:#0b1220;color:#e5e7eb;margin:0;padding:18px;max-width:640px}
h1{font-size:20px;margin:0 0 12px}h2{font-size:17px;margin:18px 0 6px}label{display:block;font-size:14px;color:#9ca3af;margin-top:8px}
input{width:100%;box-sizing:border-box;padding:12px;margin:4px 0;border-radius:8px;border:1px solid #374151;background:#111827;color:#fff;font-size:16px}
button{padding:12px 18px;border:0;border-radius:8px;background:#f97316;color:#fff;font-size:16px;font-weight:600;margin-top:8px}
ul{list-style:none;padding:0}li{background:#111827;border-radius:10px;padding:12px;margin:8px 0;word-break:break-all}
li input{background:#0b1220}summary{margin-top:8px;color:#f97316;font-weight:600;cursor:pointer}
.del{background:#374151;padding:8px 12px;font-size:14px}.row{display:flex;gap:8px;flex-wrap:wrap}small{color:#9ca3af}
input[type=radio]{width:auto;margin-right:6px}textarea{width:100%;box-sizing:border-box;padding:10px;border-radius:8px;border:1px solid #374151;background:#111827;color:#fff;font-size:13px}
a.btn{display:inline-block;padding:12px 18px;border-radius:8px;background:#374151;color:#fff;font-weight:600;text-decoration:none;margin-top:8px}
.note{background:#064e3b;border-radius:8px;padding:10px;margin-bottom:10px}.note.err{background:#7f1d1d}
</style></head><body><h1>Watchify ATV – TV-Listen (M3U)</h1>${when {
			notice == null -> ""
			notice.toIntOrNull() != null -> """<div class="note">Sicherung eingespielt: $notice Liste(n).</div>"""
			else -> """<div class="note err">Die Sicherung konnte nicht gelesen werden.</div>"""
		}}
<h2>Neue Liste</h2><form method="post" action="add">${fields(null)}<button>Liste hinzufügen</button></form>
<h2>Vorhandene Listen</h2><ul>$rows</ul>
<h2>Sichern / Wiederherstellen</h2><small>Sicherung = alle TV-Listen und Favoriten als Datei – z. B. für einen zweiten Fernseher oder nach einer Neuinstallation.</small><br>
<a class="btn" href="export" download="watchify-atv-tv-listen.json">Sicherung herunterladen</a>
<form method="post" action="import"><label>Sicherung einspielen (Datei wählen oder Inhalt einfügen)</label>
<input type="file" accept=".json,application/json,text/plain" onchange="var f=this.files[0];if(f){var r=new FileReader();r.onload=function(){document.getElementById('data').value=r.result};r.readAsText(f)}">
<textarea id="data" name="data" rows="4" required placeholder="{ &quot;app&quot;: &quot;watchify-atv&quot;, … }"></textarea>
<label><input type="radio" name="mode" value="add" checked>ergänzen (vorhandene Listen bleiben)</label>
<label><input type="radio" name="mode" value="replace">ersetzen (vorhandene Listen und Favoriten werden überschrieben)</label>
<button>Wiederherstellen</button></form>
<p><small>Die Änderungen erscheinen sofort auf dem Fernseher. Diese Seite funktioniert nur, solange dort „Listen verwalten“ offen ist.</small></p>
</body></html>"""
	}

	/** Drei Zeilen: Name, M3U-Adresse (Pflicht), EPG-Adresse (freiwillig) – leer oder mit den Werten einer Liste. */
	private fun fields(l: TtM3uList?): String = """
<label>Name</label><input name="name" value="${esc(l?.name.orEmpty())}" placeholder="z. B. Meine Sender (freiwillig)">
<label>M3U-Adresse</label><input name="url" type="url" inputmode="url" autocapitalize="off" autocorrect="off" required value="${esc(l?.url.orEmpty())}" placeholder="https://…/liste.m3u">
<label>EPG-Adresse (freiwillig)</label><input name="epg" type="url" inputmode="url" autocapitalize="off" autocorrect="off" value="${esc(l?.epg.orEmpty())}" placeholder="leer = die EPG-Adresse aus der Liste">"""

	private fun respond(out: java.io.OutputStream, status: String, type: String, text: String, extraHeaders: String = "") {
		val bytes = text.toByteArray()
		out.write("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\n${extraHeaders}Connection: close\r\n\r\n".toByteArray())
		out.write(bytes)
		out.flush()
	}

	private fun readLine(input: BufferedInputStream): String? {
		val sb = StringBuilder()
		while (true) {
			val c = input.read()
			if (c < 0) return if (sb.isEmpty()) null else sb.toString()
			if (c == '\n'.code) return sb.toString().trimEnd('\r')
			if (sb.length < 8192) sb.append(c.toChar())
		}
	}

	private fun decode(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
	private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

	private fun localIp(): String? = runCatching {
		NetworkInterface.getNetworkInterfaces().toList()
			.filter { it.isUp && !it.isLoopback }
			.sortedBy { if (it.name.startsWith("eth") || it.name.startsWith("wlan")) 0 else 1 }
			.flatMap { it.inetAddresses.toList() }
			.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
			?.hostAddress
	}.getOrNull()

	companion object {
		private const val TAG = "TtM3uWeb"
		private const val PORT = 8795
	}
}
