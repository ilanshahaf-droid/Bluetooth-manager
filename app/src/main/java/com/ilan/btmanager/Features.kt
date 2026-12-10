package com.ilan.btmanager

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Runs a mode: disconnect, then connect one by one, then volume and app. */
object ModeRunner {
    private val main = Handler(Looper.getMainLooper())

    fun run(ctx: Context, m: Mode, fromUi: Boolean) {
        val app = ctx.applicationContext
        val wasOn = Bt.isOn(app)
        if (!wasOn && !Bt.setPower(app, true)) {
            try { ctx.startActivity(Bt.requestEnableIntent()) } catch (_: Throwable) {}
            toast(app, "הדלק בלוטות' ואז הפעל שוב את המצב")
            return
        }
        Bt.initProxies(app)
        toast(app, m.emoji + " " + m.name)
        // A freshly enabled adapter needs a few seconds before it accepts connections
        val start = if (!wasOn) 4000L else if (Bt.proxiesReady()) 200L else 1500L
        main.postDelayed({
            m.disconnect.forEach { a -> Bt.device(app, a)?.let { if (Bt.isConnected(it)) Bt.disconnect(it) } }
            m.connect.forEachIndexed { i, a ->
                main.postDelayed({
                    Bt.device(app, a)?.let { if (!Bt.isConnected(it)) Bt.connect(it) }
                }, 700L + i * 1500L)
            }
            val after = 700L + m.connect.size * 1500L + 2500L
            main.postDelayed({
                if (m.volume in 0..100) Rules.setMediaVolume(app, m.volume)
                if (m.openApp.isNotEmpty()) {
                    if (fromUi) {
                        app.packageManager.getLaunchIntentForPackage(m.openApp)?.let {
                            try { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {}
                        }
                    } else Rules.openApp(app, m.openApp, m.emoji + " " + m.name)
                }
                Store.bump(); FavWidget.refresh(app)
            }, after)
        }, start)
    }
}

/** One alert per device each time its battery drops under the threshold. */
object BatteryWatch {
    private val alerted = ConcurrentHashMap.newKeySet<String>()

    fun onLevel(ctx: Context, address: String, level: Int) {
        if (level < 0) return
        Bt.batteryLevels[address] = level
        val s = Store.settings(ctx)
        if (!s.lowBattery) return
        if (level > s.lowBatteryLevel + 5) { alerted.remove(address); return }
        if (level <= s.lowBatteryLevel && alerted.add(address)) {
            val d = Bt.device(ctx, address)
            val name = if (d != null) Bt.displayName(ctx, d) else address
            Notif.show(ctx, address.hashCode() + 3, Notif.builder(ctx, Notif.CH_EVENTS)
                .setContentTitle("🔋 סוללה חלשה: $name")
                .setContentText("נשארו $level% – כדאי להטעין")
                .setContentIntent(Notif.openAppPi(ctx)).build())
        }
    }

    /** Re-check connected devices (used on unlock; no connection attempts). */
    fun checkConnected(ctx: Context) {
        Bt.bonded(ctx).filter { Bt.isConnected(it) }.forEach { d ->
            val b = Bt.battery(d)
            if (b >= 0) onLevel(ctx, d.address, b)
        }
    }

    fun forget(address: String) { alerted.remove(address) }
}

/** Saves where a device was when it disconnected. */
object LastSeen {
    private val main = Handler(Looper.getMainLooper())

    fun hasPermission(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun record(ctx: Context, address: String, done: () -> Unit) {
        if (!Store.settings(ctx).saveLocation || !hasPermission(ctx)) { done(); return }
        val lm = ctx.getSystemService(LocationManager::class.java)
        if (lm == null) { done(); return }

        var best: Location? = null
        fun consider(l: Location?) {
            if (l == null) return
            val b = best
            if (b == null || l.time > b.time + 60_000 || (l.time >= b.time - 60_000 && l.accuracy < b.accuracy)) best = l
        }
        try { lm.getProviders(true).forEach { p -> consider(lm.getLastKnownLocation(p)) } } catch (_: Throwable) {}

        var finished = false
        fun finish() {
            if (finished) return
            finished = true
            val l = best
            if (l == null) { done(); return }
            val stamp = save(ctx, address, l)
            // Street name in the background (needs internet; skipped quietly if unavailable)
            Thread {
                try {
                    @Suppress("DEPRECATION")
                    val a = Geocoder(ctx, Locale("he")).getFromLocation(l.latitude, l.longitude, 1)?.firstOrNull()
                    if (a != null) {
                        val place = listOfNotNull(
                            listOfNotNull(a.thoroughfare, a.subThoroughfare).joinToString(" ").ifBlank { null },
                            a.locality
                        ).joinToString(", ")
                        if (place.isNotBlank()) {
                            val c = Store.get(ctx, address)
                            if (c.lastTime == stamp) main.post { Store.put(ctx, c.copy(lastPlace = place)) }
                        }
                    }
                } catch (_: Throwable) {}
                main.post { done() }
            }.start()
        }

        // Ask for a fresh fix too; use whatever we have after 7 s
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                val provider = when {
                    Build.VERSION.SDK_INT >= 31 && lm.isProviderEnabled("fused") -> "fused"
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                    else -> LocationManager.GPS_PROVIDER
                }
                lm.getCurrentLocation(provider, CancellationSignal(), ctx.mainExecutor) { l ->
                    if (l != null) { consider(l); if (l.accuracy < 100) finish() }
                }
            } catch (_: Throwable) {}
        }
        main.postDelayed({ finish() }, 7000)
    }

    private fun save(ctx: Context, address: String, l: Location): Long {
        val stamp = System.currentTimeMillis()
        val c = Store.get(ctx, address)
        Store.put(ctx, c.copy(lastLat = l.latitude, lastLon = l.longitude, lastAcc = l.accuracy,
            lastTime = stamp, lastPlace = ""))
        return stamp
    }

    fun mapIntent(c: DevCfg, label: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("geo:${c.lastLat},${c.lastLon}?q=${c.lastLat},${c.lastLon}(" + Uri.encode(label) + ")"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

fun whenText(t: Long): String {
    if (t <= 0) return ""
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = t }
    val hm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))
    val sameYear = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
    val dayDiff = now.get(Calendar.DAY_OF_YEAR) - then.get(Calendar.DAY_OF_YEAR)
    return when {
        sameYear && dayDiff == 0 -> "היום $hm"
        sameYear && dayDiff == 1 -> "אתמול $hm"
        else -> SimpleDateFormat("d/M HH:mm", Locale.getDefault()).format(Date(t))
    }
}
