package org.jellyfin.androidtv.tt

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reihenfolge und Sichtbarkeit der Knöpfe in der oberen Leiste (Live TV, Multiview, TV-Listen, Favoriten, Pluto TV,
 * Samsung TV Plus, Rakuten TV). Einstellbar unter Einstellungen → „Obere Leiste“ oder direkt in der Leiste
 * (OK lang auf einem Knopf, dann ◀ ▶). Startseite, Suche und Einstellungen bleiben fest.
 */
object TtBarOrder {
	const val LIVE = "live"
	const val MULTIVIEW = "multiview"
	const val M3U = "m3u"
	const val FAVORITES = "favorites"
	const val PLUTO = "pluto"
	const val SAMSUNG = "samsung"
	const val RAKUTEN = "rakuten"

	val DEFAULT = listOf(LIVE, MULTIVIEW, M3U, FAVORITES, PLUTO, SAMSUNG, RAKUTEN)

	data class State(val order: List<String> = DEFAULT, val hidden: Set<String> = emptySet()) {
		fun visible(keys: Collection<String> = DEFAULT): List<String> = order.filter { it in keys && it !in hidden }
	}

	private const val PREFS = "tt_bar"
	private const val KEY_ORDER = "order"
	private const val KEY_HIDDEN = "hidden"

	private val _state = MutableStateFlow(State())
	val state: StateFlow<State> = _state.asStateFlow()
	private var prefs: android.content.SharedPreferences? = null

	fun init(context: Context) {
		if (prefs != null) return
		val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		prefs = p
		val saved = p.getString(KEY_ORDER, null)?.split(',')?.filter { it in DEFAULT }.orEmpty().distinct()
		// neue Knöpfe (spätere Versionen) an ihrer Standardstelle einfügen
		val order = saved.toMutableList()
		DEFAULT.forEachIndexed { i, key -> if (key !in order) order.add(i.coerceAtMost(order.size), key) }
		val hidden = p.getString(KEY_HIDDEN, null)?.split(',')?.filter { it in DEFAULT }.orEmpty().toSet()
		_state.value = State(order, hidden)
	}

	fun title(context: Context, key: String): String = when (key) {
		LIVE -> context.getString(org.jellyfin.androidtv.R.string.tt_live_tv)
		MULTIVIEW -> context.getString(org.jellyfin.androidtv.R.string.tt_multiview)
		M3U -> TtM3uTv.title
		FAVORITES -> TtFavoritesTv.title
		PLUTO -> TtPluto.title
		SAMSUNG -> TtSamsungTv.title
		RAKUTEN -> TtRakutenTv.title
		else -> key
	}

	/** Knopf ein- bzw. ausblenden. */
	fun toggle(key: String) = save(_state.value.let { s -> s.copy(hidden = if (key in s.hidden) s.hidden - key else s.hidden + key) })

	/**
	 * [key] um [step] Plätze verschieben – nur zwischen den Knöpfen aus [among] (z. B. den gerade sichtbaren), die
	 * übrigen behalten ihren Platz. false = ging nicht (schon am Rand).
	 */
	fun move(key: String, step: Int, among: Collection<String> = DEFAULT): Boolean {
		val s = _state.value
		val slots = s.order.withIndex().filter { it.value in among }.map { it.index }
		val keys = slots.map { s.order[it] }.toMutableList()
		val i = keys.indexOf(key)
		val j = i + step
		if (i < 0 || j !in keys.indices) return false
		keys.add(j, keys.removeAt(i))
		val order = s.order.toMutableList()
		slots.forEachIndexed { n, slot -> order[slot] = keys[n] }
		save(s.copy(order = order))
		return true
	}

	fun reset() = save(State())

	private fun save(s: State) {
		_state.value = s
		prefs?.edit()?.putString(KEY_ORDER, s.order.joinToString(","))?.putString(KEY_HIDDEN, s.hidden.joinToString(","))?.apply()
	}
}
