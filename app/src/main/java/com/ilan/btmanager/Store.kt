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
    val favOrder: Int = 1000,        // position among favourites (user drag order)
    // where/when it last disconnected
    val lastLat: Double = 0.0,
    val lastLon: Double = 0.0,
    val lastAcc: Float = 0f,
    val lastTime: Long = 0L,         // 0 = no saved location
    val lastPlace: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("address", address).put("alias", alias).put("cat", cat?.name ?: "")
        .put("favorite", favorite).put("hidden", hidden).put("autoConnect", autoConnect)
        .put("priority", priority).put("onConnectApp", onConnectApp)
        .put("onConnectVolume", onConnectVolume).put("notifyConnect", notifyConnect)
        .put("notifyDisconnect", notifyDisconnect).put("favOrder", favOrder)
        .put("lastLat", lastLat).put("lastLon", lastLon).put("lastAcc", lastAcc.toDouble())
        .put("lastTime", lastTime).put("lastPlace", lastPlace)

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
            favOrder = o.optInt("favOrder", 1000),
            lastLat = o.optDouble("lastLat", 0.0),
            lastLon = o.optDouble("lastLon", 0.0),
            lastAcc = o.optDouble("lastAcc", 0.0).toFloat(),
            lastTime = o.optLong("lastTime", 0L),
            lastPlace = o.optString("lastPlace"),
        )
    }
}

data class AppSettings(
    val keepService: Boolean = true,
    val autoOnBtOn: Boolean = true,
    val autoOnUnlock: Boolean = false,
    val suggestNew: Boolean = true,
    val tileDevice: String = "",     // address shown on the quick-settings tile, "" = first favourite
    val lowBattery: Boolean = true,
    val lowBatteryLevel: Int = 20,
    val saveLocation: Boolean = true,
    val showModes: Boolean = true,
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
            lowBattery = p.getBoolean("lowBattery", true),
            lowBatteryLevel = p.getInt("lowBatteryLevel", 20),
            saveLocation = p.getBoolean("saveLocation", true),
            showModes = p.getBoolean("showModes", true),
        )
    }

    fun saveSettings(ctx: Context, s: AppSettings) {
        prefs(ctx).edit()
            .putBoolean("keepService", s.keepService).putBoolean("autoOnBtOn", s.autoOnBtOn)
            .putBoolean("autoOnUnlockV2", s.autoOnUnlock).putBoolean("suggestNew", s.suggestNew)
            .putString("tileDevice", s.tileDevice)
            .putBoolean("lowBattery", s.lowBattery).putInt("lowBatteryLevel", s.lowBatteryLevel)
            .putBoolean("saveLocation", s.saveLocation)
            .putBoolean("showModes", s.showModes).apply()
        bump()
    }

    /** New devices the user said "ignore" to — never suggested again. */
    fun ignored(ctx: Context): Set<String> = prefs(ctx).getStringSet("ignored", emptySet()) ?: emptySet()
    fun ignore(ctx: Context, address: String) {
        prefs(ctx).edit().putStringSet("ignored", ignored(ctx) + address).apply(); bump()
    }
}

/** A one-tap set of actions, e.g. "נהיגה": connect the car, disconnect the speaker, open an app. */
data class Mode(
    val id: String,
    val name: String = "מצב חדש",
    val emoji: String = "✨",
    val connect: List<String> = emptyList(),
    val disconnect: List<String> = emptyList(),
    val openApp: String = "",
    val volume: Int = -1,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("emoji", emoji)
        .put("connect", JSONArray(connect)).put("disconnect", JSONArray(disconnect))
        .put("openApp", openApp).put("volume", volume)

    companion object {
        private fun list(a: JSONArray?): List<String> =
            if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }

        fun fromJson(o: JSONObject) = Mode(
            id = o.getString("id"), name = o.optString("name", "מצב"), emoji = o.optString("emoji", "✨"),
            connect = list(o.optJSONArray("connect")), disconnect = list(o.optJSONArray("disconnect")),
            openApp = o.optString("openApp"), volume = o.optInt("volume", -1),
        )
    }
}

object Modes {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("bt", Context.MODE_PRIVATE)

    fun all(ctx: Context): List<Mode> = try {
        val a = JSONArray(prefs(ctx).getString("modes", "[]"))
        (0 until a.length()).map { Mode.fromJson(a.getJSONObject(it)) }
    } catch (_: Throwable) { emptyList() }

    fun get(ctx: Context, id: String): Mode? = all(ctx).firstOrNull { it.id == id }

    private fun saveAll(ctx: Context, list: List<Mode>) {
        val a = JSONArray(); list.forEach { a.put(it.toJson()) }
        prefs(ctx).edit().putString("modes", a.toString()).apply()
        Store.bump(); FavWidget.refresh(ctx)
    }

    fun put(ctx: Context, m: Mode) {
        val list = all(ctx).toMutableList()
        val i = list.indexOfFirst { it.id == m.id }
        if (i >= 0) list[i] = m else list.add(m)
        saveAll(ctx, list)
    }

    fun delete(ctx: Context, id: String) = saveAll(ctx, all(ctx).filter { it.id != id })
}
