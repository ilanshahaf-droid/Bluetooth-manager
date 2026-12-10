package com.ilan.btmanager

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast

/** Connection events (allowed for manifest receivers) and boot. */
class BtReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                WatchService.startIfWanted(ctx); FavWidget.refresh(ctx)
            }
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                val d = deviceExtra(intent) ?: return
                val pending = goAsync()
                Rules.onConnected(ctx.applicationContext, d.address) { pending.finish() }
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                val d = deviceExtra(intent) ?: return
                Rules.onDisconnected(ctx.applicationContext, d.address)
                val pending = goAsync()
                LastSeen.record(ctx.applicationContext, d.address) { pending.finish() }
            }
        }
    }
}

@Suppress("DEPRECATION")
fun deviceExtra(intent: Intent): BluetoothDevice? =
    try { intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE) } catch (_: Throwable) { null }

/** Buttons on the widget and on notifications. */
class ActionReceiver : BroadcastReceiver() {
    companion object {
        const val TOGGLE = "com.ilan.btmanager.TOGGLE"
        const val POWER = "com.ilan.btmanager.POWER"
        const val PAIR = "com.ilan.btmanager.PAIR"
        const val IGNORE = "com.ilan.btmanager.IGNORE"
        const val MODE = "com.ilan.btmanager.MODE"
        const val EXTRA_ADDR = "addr"
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        val addr = intent.getStringExtra(EXTRA_ADDR) ?: ""
        when (intent.action) {
            TOGGLE -> toggleDevice(ctx, addr)
            POWER -> {
                val on = Bt.isOn(ctx)
                if (!Bt.setPower(ctx, !on) && !on) {
                    try { ctx.startActivity(Bt.requestEnableIntent()) } catch (_: Throwable) {}
                }
            }
            PAIR -> {
                cancel(ctx, addr.hashCode() + 7)
                val d = Bt.device(ctx, addr)
                if (d != null && Bt.pair(d)) toast(ctx, "מצמד… אשר בחלון שייפתח")
                else toast(ctx, "הצימוד לא התחיל, נסה מתוך האפליקציה")
            }
            IGNORE -> { Store.ignore(ctx, addr); cancel(ctx, addr.hashCode() + 7) }
            MODE -> Modes.get(ctx, addr)?.let { ModeRunner.run(ctx, it, fromUi = false) }
        }
    }

    private fun cancel(ctx: Context, id: Int) {
        try { ctx.getSystemService(android.app.NotificationManager::class.java).cancel(id) } catch (_: Throwable) {}
    }
}

/**
 * Connects a disconnected device or disconnects a connected one.
 * If the phone refuses the direct connect, the system Bluetooth screen opens instead.
 */
fun toggleDevice(ctx: Context, addr: String) {
    if (!Bt.isOn(ctx)) {
        if (!Bt.setPower(ctx, true)) {
            try { ctx.startActivity(Bt.requestEnableIntent()) } catch (_: Throwable) {}
            return
        }
    }
    Bt.initProxies(ctx)
    val d = Bt.device(ctx, addr) ?: return
    val name = Bt.displayName(ctx, d)
    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
        if (Bt.isConnected(d)) {
            if (Bt.disconnect(d)) toast(ctx, "מנתק את $name")
            else { toast(ctx, "לא הצלחתי לנתק ישירות"); openSettings(ctx) }
        } else {
            if (Bt.connect(d)) toast(ctx, "מתחבר ל-$name…")
            else { toast(ctx, "החיבור הישיר נחסם, פותח את הגדרות הבלוטות'"); openSettings(ctx) }
        }
        Store.bump(); FavWidget.refresh(ctx)
    }, if (Bt.proxiesReady()) 0L else 1200L)
}

private fun openSettings(ctx: Context) {
    try { ctx.startActivity(Bt.settingsIntent()) } catch (_: Throwable) {}
}

fun toast(ctx: Context, s: String) {
    try { Toast.makeText(ctx.applicationContext, s, Toast.LENGTH_SHORT).show() } catch (_: Throwable) {}
}
