package com.ilan.btmanager

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class Cat(val label: String, val emoji: String) {
    AUDIO("אוזניות ורמקולים", "🎧"),
    CAR("רכב", "🚗"),
    WATCH("שעונים", "⌚"),
    COMPUTER("מחשב ומקלדת", "💻"),
    OTHER("אחר", "📱"),
}

/** Everything the user set for one paired device. */
data class DevCfg(
    val address: String,
    val alias: String = "",
    val cat: Cat? = null,            // null = guessed from the device class
    val favorite: Boolean = false,
    val hidden: Boolean = false,
    val autoConnect: Boolean = false,
    val priority: Int = 3,           // 1 = highest
    val onConnectApp: String = "",   // package to open when it connects
    val onConnectVolume: Int = -1,   // media volume % to set when it connects, -1 = leave
    val notifyConnect: Boolean = false,
    val notifyDisconnect: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("address", address).put("alias", alias).put("cat", cat?.name ?: "")
        .put("favorite", favorite).put("hidden", hidden).put("autoConnect", autoConnect)
        .put("priority", priority).put("onConnectApp", onConnectApp)
        .put("onConnectVolume", onConnectVolume).put("notifyConnect", notifyConnect)
        .put("notifyDisconnect", notifyDisconnect)

    companion object {
        fun fromJson(o: JSONObject) = DevCfg(
            address = o.getString("address"),
            alias = o.optString("alias"),
            cat = o.optString("cat").takeIf { it.isNotEmpty() }?.let { n -> Cat.values().firstOrNull { it.name == n } },
            favorite = o.optBoolean("favorite"),
            hidden = o.optBoolean("hidden"),
            autoConnect = o.optBoolean("autoConnect"),
            priority = o.optInt("priority", 3),
            onConnectApp = o.optString("onConnectApp"),
            onConnectVolume = o.optInt("onConnectVolume", -1),
            notifyConnect = o.optBoolean("notifyConnect"),
            notifyDisconnect = o.optBoolean("notifyDisconnect"),
        )
    }
}

data class AppSettings(
    val keepService: Boolean = true,
    val autoOnBtOn: Boolean = true,
    val autoOnUnlock: Boolean = false,
    val suggestNew: Boolean = true,
    val tileDevice: String = "",     // address shown on the quick-settings tile, "" = first favourite
)

object Store {
    /** Bumped on every change (settings, devices, connection events) so screens refresh. */
    val version = MutableStateFlow(0)
    fun bump() { version.value = version.value + 1 }

    private const val PREFS = "bt"
    private var cache: MutableMap<String, DevCfg>? = null

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun all(ctx: Context): Map<String, DevCfg> {
        cache?.let { return it }
        val m = mutableMapOf<String, DevCfg>()
        try {
            val arr = JSONArray(prefs(ctx).getString("devices", "[]"))
            for (i in 0 until arr.length()) {
                val d = DevCfg.fromJson(arr.getJSONObject(i)); m[d.address] = d
            }
        } catch (_: Throwable) {}
        cache = m
        return m
    }

    fun get(ctx: Context, address: String): DevCfg = all(ctx)[address] ?: DevCfg(address)

    @Synchronized
    fun put(ctx: Context, cfg: DevCfg) {
        all(ctx)
        val m = cache!!
        m[cfg.address] = cfg
        val arr = JSONArray(); m.values.forEach { arr.put(it.toJson()) }
        prefs(ctx).edit().putString("devices", arr.toString()).apply()
        bump()
        FavWidget.refresh(ctx)
    }

    fun settings(ctx: Context): AppSettings {
        val p = prefs(ctx)
        return AppSettings(
            keepService = p.getBoolean("keepService", true),
            autoOnBtOn = p.getBoolean("autoOnBtOn", true),
            autoOnUnlock = p.getBoolean("autoOnUnlockV2", false),
            suggestNew = p.getBoolean("suggestNew", true),
            tileDevice = p.getString("tileDevice", "") ?: "",
        )
    }

    fun saveSettings(ctx: Context, s: AppSettings) {
        prefs(ctx).edit()
            .putBoolean("keepService", s.keepService).putBoolean("autoOnBtOn", s.autoOnBtOn)
            .putBoolean("autoOnUnlockV2", s.autoOnUnlock).putBoolean("suggestNew", s.suggestNew)
            .putString("tileDevice", s.tileDevice).apply()
        bump()
    }

    /** New devices the user said "ignore" to — never suggested again. */
    fun ignored(ctx: Context): Set<String> = prefs(ctx).getStringSet("ignored", emptySet()) ?: emptySet()
    fun ignore(ctx: Context, address: String) {
        prefs(ctx).edit().putStringSet("ignored", ignored(ctx) + address).apply(); bump()
    }
}
