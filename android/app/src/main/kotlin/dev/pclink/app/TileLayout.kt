package dev.pclink.app

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Rows of tile keys for the PC page. Without a saved order the default rows stay as they are (CPU beside GPU, …). With
 * one, tiles go two by two in that order; tiles it does not know yet (a new disk) come last. Pure, so it is unit-tested.
 */
fun arrangeTiles(defaultRows: List<List<String>>, saved: List<String>?): List<List<String>> {
    val rows = defaultRows.filter { it.isNotEmpty() }
    if (saved == null) return rows
    val present = rows.flatten()
    return (saved.filter { it in present } + present.filter { it !in saved }).chunked(2)
}

/** [from] and [to] swap places; every other tile stays where it was. Pure, so it is unit-tested. */
fun moveTile(order: List<String>, from: String, to: String): List<String> {
    val i = order.indexOf(from)
    val j = order.indexOf(to)
    if (i < 0 || j < 0 || i == j) return order
    return order.toMutableList().apply { this[i] = to; this[j] = from }
}

/** The order the person chose for the PC page's tiles, per PC, on this phone only. */
@Singleton
class TileLayoutStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("pclink_layout", Context.MODE_PRIVATE)
    private val _orders = MutableStateFlow(
        prefs.all.mapNotNull { (k, v) -> if (k.startsWith(PREFIX) && v is String) k.removePrefix(PREFIX) to v.split('\n') else null }.toMap(),
    )
    val orders: StateFlow<Map<String, List<String>>> = _orders.asStateFlow()

    /** Saves [shown] (the tiles on screen now) and remembers tiles missing for the moment (they come back last). */
    fun save(deviceId: String, shown: List<String>) {
        val order = shown + (_orders.value[deviceId].orEmpty().filter { it !in shown })
        prefs.edit().putString(PREFIX + deviceId, order.joinToString("\n")).apply()
        _orders.value = _orders.value + (deviceId to order)
    }

    fun reset(deviceId: String) {
        prefs.edit().remove(PREFIX + deviceId).apply()
        _orders.value = _orders.value - deviceId
    }

    private companion object {
        const val PREFIX = "tiles_"
    }
}

/**
 * Whether the VPN switch shows next to "Atualizar" on the PC list (0.11.1). Hidden once the person confirms; it stays
 * hidden without asking again until they turn it back on in Perfil. This phone only.
 */
@Singleton
class VpnSwitchStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("pclink_layout", Context.MODE_PRIVATE)
    private val _shown = MutableStateFlow(prefs.getBoolean(KEY, true))
    val shown: StateFlow<Boolean> = _shown.asStateFlow()

    fun set(shown: Boolean) {
        prefs.edit().putBoolean(KEY, shown).apply()
        _shown.value = shown
    }

    private companion object {
        const val KEY = "vpn_switch_on_list"
    }
}
