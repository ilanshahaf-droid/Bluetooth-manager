package com.ilan.btmanager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings

object Notif {
    const val CH_EVENTS = "events"
    const val CH_NEW = "new_devices"
    const val CH_SERVICE = "service_quiet"   // new id: badge setting can't change on an existing channel

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_EVENTS, "חיבור וניתוק", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_NEW, "מכשירים חדשים בסביבה", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_SERVICE, "שירות ברקע", NotificationManager.IMPORTANCE_MIN).apply {
            setShowBadge(false)   // no "1" on the app icon for the permanent service notice
        })
        try { nm.deleteNotificationChannel("service") } catch (_: Throwable) {}
    }

    fun openAppPi(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun builder(ctx: Context, channel: String): Notification.Builder =
        Notification.Builder(ctx, channel).setSmallIcon(R.drawable.ic_bt).setAutoCancel(true)
            .setColor(0xFF2F6BFF.toInt())

    fun action(ctx: Context, title: String, pi: PendingIntent): Notification.Action =
        Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(ctx, R.drawable.ic_bt), title, pi).build()

    fun show(ctx: Context, id: Int, n: Notification) {
        try { ctx.getSystemService(NotificationManager::class.java).notify(id, n) } catch (_: Throwable) {}
    }
}

/** What happens when a paired device connects or disconnects. */
object Rules {
    private val main = Handler(Looper.getMainLooper())

    fun onConnected(ctx: Context, address: String, done: () -> Unit) {
        Bt.markAcl(address, true)
        Store.bump(); FavWidget.refresh(ctx); FavTileService.refresh(ctx)
        val cfg = Store.get(ctx, address)
        val d = Bt.device(ctx, address)
        val name = if (d != null) Bt.displayName(ctx, d) else address
        val nid = address.hashCode()

        if (cfg.notifyConnect) {
            Notif.show(ctx, nid, Notif.builder(ctx, Notif.CH_EVENTS)
                .setContentTitle("התחבר: $name").setContentIntent(Notif.openAppPi(ctx)).build())
        }
        // Audio routing switches a moment after the link is up, so wait before touching the volume.
        main.postDelayed({
            if (cfg.onConnectVolume in 0..100) setMediaVolume(ctx, cfg.onConnectVolume)
            if (cfg.onConnectApp.isNotEmpty()) openApp(ctx, cfg.onConnectApp, "$name התחבר")
            done()
        }, 2500)
    }

    fun onDisconnected(ctx: Context, address: String) {
        Bt.markAcl(address, false)
        BatteryWatch.forget(address)
        Store.bump(); FavWidget.refresh(ctx); FavTileService.refresh(ctx)
        val cfg = Store.get(ctx, address)
        if (cfg.notifyDisconnect) {
            val d = Bt.device(ctx, address)
            val name = if (d != null) Bt.displayName(ctx, d) else address
            Notif.show(ctx, address.hashCode(), Notif.builder(ctx, Notif.CH_EVENTS)
                .setContentTitle("התנתק: $name").setContentIntent(Notif.openAppPi(ctx)).build())
        }
    }

    fun setMediaVolume(ctx: Context, percent: Int) {
        try {
            val am = ctx.getSystemService(AudioManager::class.java)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (max * percent + 50) / 100, 0)
        } catch (_: Throwable) {}
    }

    /**
     * Android only lets an app open another app from the background when it may draw over
     * other apps. Without that permission a notification is shown instead, one tap opens it.
     */
    fun openApp(ctx: Context, pkg: String, title: String) {
        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return
        if (Settings.canDrawOverlays(ctx)) {
            try { ctx.startActivity(launch); return } catch (_: Throwable) {}
        }
        val label = appLabel(ctx, pkg)
        val pi = PendingIntent.getActivity(ctx, pkg.hashCode(), launch,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        Notif.show(ctx, pkg.hashCode(), Notif.builder(ctx, Notif.CH_EVENTS)
            .setContentTitle(title).setContentText("הקש לפתיחת $label")
            .setContentIntent(pi).build())
    }

    fun appLabel(ctx: Context, pkg: String): String = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { pkg }
}

/** Connects the "auto-connect" devices, one per category, in priority order. */
object AutoConnect {
    private val main = Handler(Looper.getMainLooper())
    private var lastRun = 0L
    private val lastAttempt = mutableMapOf<String, Long>()
    private var cooldownMs = 0L

    /**
     * Every failed attempt makes Android show "can't connect", so a device that is not
     * nearby is not retried until [perDeviceCooldownMs] has passed.
     */
    fun run(ctx: Context, throttleMs: Long = 0, perDeviceCooldownMs: Long = 0) {
        cooldownMs = perDeviceCooldownMs
        val now = System.currentTimeMillis()
        if (throttleMs > 0 && now - lastRun < throttleMs) return
        lastRun = now
        if (!Bt.isOn(ctx)) return
        if (!Bt.proxiesReady()) {
            Bt.initProxies(ctx)
            main.postDelayed({ runNow(ctx) }, 1500)
        } else runNow(ctx)
    }

    private fun runNow(ctx: Context) {
        val bonded = Bt.bonded(ctx).associateBy { it.address }
        val connected = Bt.connectedAddresses(ctx)
        val auto = Store.all(ctx).values.filter { it.autoConnect && bonded.containsKey(it.address) }
        auto.groupBy { cfg -> cfg.cat ?: Bt.guessCat(bonded.getValue(cfg.address)) }.forEach { (_, group) ->
            if (group.any { connected.contains(it.address) }) return@forEach   // something in this group is already on
            tryInOrder(ctx, group.sortedBy { it.priority }.map { it.address })
        }
    }

    private fun tryInOrder(ctx: Context, addresses: List<String>) {
        val first = addresses.firstOrNull() ?: return
        val d = Bt.device(ctx, first) ?: return tryInOrder(ctx, addresses.drop(1))
        val now = System.currentTimeMillis()
        if (cooldownMs > 0 && now - (lastAttempt[first] ?: 0L) < cooldownMs) return tryInOrder(ctx, addresses.drop(1))
        lastAttempt[first] = now
        Bt.connect(d)
        main.postDelayed({
            if (!Bt.isConnected(d)) tryInOrder(ctx, addresses.drop(1))
        }, 8000)
    }
}
