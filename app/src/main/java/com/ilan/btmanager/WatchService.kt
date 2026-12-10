package com.ilan.btmanager

import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * Small always-on service. Android does not deliver "Bluetooth turned on" or "screen
 * unlocked" to closed apps, so this keeps a listener alive for auto-connect and for
 * suggesting new nearby devices.
 */
class WatchService : Service() {
    companion object {
        private const val NID = 1001
        const val BATTERY_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"

        fun startIfWanted(ctx: Context) {
            if (!Store.settings(ctx).keepService) return
            try { ctx.startForegroundService(Intent(ctx, WatchService::class.java)) } catch (_: Throwable) {}
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, WatchService::class.java)) }
    }

    private val main = Handler(Looper.getMainLooper())
    private val suggested = mutableSetOf<String>()
    private var scanning = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val s = Store.settings(c)
            when (i.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    Store.bump(); FavWidget.refresh(c); FavTileService.refresh(c)
                    if (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_ON) {
                        Bt.initProxies(c)
                        if (s.autoOnBtOn) main.postDelayed({ AutoConnect.run(c) }, 3000)
                        if (s.suggestNew) main.postDelayed({ scanForNew() }, 15000)
                    }
                }
                Intent.ACTION_USER_PRESENT -> {
                    if (s.autoOnUnlock) AutoConnect.run(c, throttleMs = 5 * 60_000, perDeviceCooldownMs = 30 * 60_000)
                    BatteryWatch.checkConnected(c)
                }
                BATTERY_CHANGED -> {
                    val d = deviceExtra(i) ?: return
                    BatteryWatch.onLevel(c, d.address, i.getIntExtra("android.bluetooth.device.extra.BATTERY_LEVEL", -1))
                    Store.bump(); FavWidget.refresh(c)
                }
                BluetoothDevice.ACTION_FOUND -> if (scanning) onFound(c, i)
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> scanning = false
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notif.channels(this)
        val n = Notif.builder(this, Notif.CH_SERVICE)
            .setContentTitle("שומר על חיבורי הבלוטות'")
            .setContentText("חיבור אוטומטי והצעות למכשירים חדשים")
            .setContentIntent(Notif.openAppPi(this)).setOngoing(true).setAutoCancel(false).build()
        startForeground(NID, n)
        val f = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BATTERY_CHANGED)
        }
        registerReceiver(receiver, f)
        Bt.initProxies(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Store.settings(this).keepService) { stopSelf(); return START_NOT_STICKY }
        return START_STICKY
    }

    override fun onDestroy() {
        try { unregisterReceiver(receiver) } catch (_: Throwable) {}
        super.onDestroy()
    }

    @Suppress("MissingPermission")
    private fun scanForNew() {
        val a = Bt.adapter(this) ?: return
        try {
            if (a.isEnabled && !a.isDiscovering) { scanning = a.startDiscovery() }
        } catch (_: Throwable) {}
        main.postDelayed({ try { if (scanning) a.cancelDiscovery() } catch (_: Throwable) {}; scanning = false }, 12000)
    }

    @Suppress("MissingPermission")
    private fun onFound(c: Context, i: Intent) {
        val d = deviceExtra(i) ?: return
        val name: String = (try { d.name } catch (_: Throwable) { null }) ?: return       // nameless = probably not a gadget you'd pair
        if (d.bondState != BluetoothDevice.BOND_NONE) return
        if (d.address in suggested || d.address in Store.ignored(c)) return
        suggested.add(d.address)

        fun action(act: String, code: Int) = PendingIntent.getBroadcast(c, d.address.hashCode() + code,
            Intent(c, ActionReceiver::class.java).setAction(act).putExtra(ActionReceiver.EXTRA_ADDR, d.address),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val n = Notif.builder(c, Notif.CH_NEW)
            .setContentTitle("מכשיר חדש בסביבה: $name")
            .setContentText("לצמד אותו לטלפון?")
            .setContentIntent(Notif.openAppPi(c))
            .addAction(Notif.action(c, "צמד", action(ActionReceiver.PAIR, 1)))
            .addAction(Notif.action(c, "התעלם", action(ActionReceiver.IGNORE, 2)))
            .build()
        Notif.show(c, d.address.hashCode() + 7, n)
    }
}
