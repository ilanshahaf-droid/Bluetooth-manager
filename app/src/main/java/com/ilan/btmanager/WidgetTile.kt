package com.ilan.btmanager

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.bluetooth.BluetoothDevice
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.View
import android.widget.RemoteViews

/** Favourites, highest priority first, then by name. */
fun favourites(ctx: Context): List<BluetoothDevice> {
    val cfg = Store.all(ctx)
    return Bt.bonded(ctx).filter { cfg[it.address]?.favorite == true }
        .sortedWith(compareBy({ cfg[it.address]?.favOrder ?: 1000 }, { Bt.displayName(ctx, it) }))
}

class FavWidget : AppWidgetProvider() {
    companion object {
        private val NAMES = intArrayOf(R.id.name0, R.id.name1, R.id.name2, R.id.name3)
        private val STATES = intArrayOf(R.id.state0, R.id.state1, R.id.state2, R.id.state3)
        private val SLOTS = intArrayOf(R.id.slot0, R.id.slot1, R.id.slot2, R.id.slot3)

        fun refresh(ctx: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, FavWidget::class.java))
                ids.forEach { id -> mgr.updateAppWidget(id, views(ctx, mgr.getAppWidgetOptions(id))) }
            } catch (_: Throwable) {}
        }

        private fun pi(ctx: Context, action: String, addr: String, code: Int) = PendingIntent.getBroadcast(
            ctx, code, Intent(ctx, ActionReceiver::class.java).setAction(action).putExtra(ActionReceiver.EXTRA_ADDR, addr),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        /**
         * Picks a layout by size: one row (e.g. 4x1) gets the compact strip, taller widgets get
         * the full layout, and the modes row only when there is room for it.
         * Android 12+ switches between them by itself as the widget is resized.
         */
        fun views(ctx: Context, opts: Bundle?): RemoteViews {
            if (Build.VERSION.SDK_INT >= 31) {
                return RemoteViews(mapOf(
                    SizeF(100f, 40f) to build(ctx, compact = true, slots = 2, withModes = false),
                    SizeF(180f, 40f) to build(ctx, compact = true, slots = 3, withModes = false),
                    SizeF(240f, 40f) to build(ctx, compact = true, slots = 4, withModes = false),
                    SizeF(100f, 95f) to build(ctx, compact = false, slots = 2, withModes = false),
                    SizeF(180f, 95f) to build(ctx, compact = false, slots = 4, withModes = false),
                    SizeF(180f, 150f) to build(ctx, compact = false, slots = 4, withModes = true),
                ))
            }
            val w = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 250
            val h = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 110
            val slots = when { w < 180 -> 2; w < 240 -> 3; else -> 4 }
            return build(ctx, compact = h in 1 until 95, slots = slots, withModes = h >= 150 || h == 0)
        }

        private fun build(ctx: Context, compact: Boolean, slots: Int, withModes: Boolean): RemoteViews {
            val v = RemoteViews(ctx.packageName, if (compact) R.layout.widget_compact else R.layout.widget_fav)
            val on = Bt.isOn(ctx)
            if (on) Bt.initProxies(ctx)
            v.setInt(R.id.power, "setBackgroundResource", if (on) R.drawable.btn_round else R.drawable.btn_round_off)
            v.setOnClickPendingIntent(R.id.power, pi(ctx, ActionReceiver.POWER, "", 50))
            v.setOnClickPendingIntent(R.id.openApp, Notif.openAppPi(ctx))
            if (!compact) v.setOnClickPendingIntent(R.id.title, Notif.openAppPi(ctx))

            val favs = favourites(ctx).take(slots)
            for (i in 0 until 4) {
                val d = favs.getOrNull(i)
                if (d == null) {
                    if (i == 0) {
                        v.setViewVisibility(SLOTS[0], View.VISIBLE)
                        v.setTextViewText(NAMES[0], "אין מועדפים")
                        v.setTextViewText(STATES[0], "סמן ⭐ באפליקציה")
                        v.setInt(SLOTS[0], "setBackgroundResource", R.drawable.slot_off)
                        v.setOnClickPendingIntent(SLOTS[0], Notif.openAppPi(ctx))
                    } else v.setViewVisibility(SLOTS[i], View.GONE)
                    continue
                }
                val connected = on && Bt.isConnected(d)
                val bat = if (connected) Bt.battery(d) else -1
                v.setViewVisibility(SLOTS[i], View.VISIBLE)
                v.setTextViewText(NAMES[i], Bt.catOf(ctx, d).emoji + " " + Bt.displayName(ctx, d))
                v.setTextViewText(STATES[i], when {
                    !on -> "כבוי"
                    connected && bat >= 0 -> "מחובר · $bat%"
                    connected -> "מחובר"
                    else -> "הקש לחיבור"
                })
                v.setInt(SLOTS[i], "setBackgroundResource", if (connected) R.drawable.slot_on else R.drawable.slot_off)
                v.setTextColor(NAMES[i], if (connected) 0xFFFFFFFF.toInt() else 0xFF1C2433.toInt())
                v.setTextColor(STATES[i], if (connected) 0xDDFFFFFF.toInt() else 0xFF5B6576.toInt())
                v.setOnClickPendingIntent(SLOTS[i], pi(ctx, ActionReceiver.TOGGLE, d.address, 100 + i))
            }
            if (compact) return v
            // modes row (up to 3)
            val modes = if (withModes && Store.settings(ctx).showModes) Modes.all(ctx).take(3) else emptyList()
            val modeIds = intArrayOf(R.id.mode0, R.id.mode1, R.id.mode2)
            v.setViewVisibility(R.id.modesRow, if (modes.isEmpty()) View.GONE else View.VISIBLE)
            for (i in 0 until 3) {
                val m = modes.getOrNull(i)
                if (m == null) { v.setViewVisibility(modeIds[i], View.INVISIBLE); continue }
                v.setViewVisibility(modeIds[i], View.VISIBLE)
                v.setTextViewText(modeIds[i], m.emoji + " " + m.name)
                v.setOnClickPendingIntent(modeIds[i], pi(ctx, ActionReceiver.MODE, m.id, 200 + i))
            }
            return v
        }
    }

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> mgr.updateAppWidget(id, views(ctx, mgr.getAppWidgetOptions(id))) }
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, newOptions: Bundle) {
        mgr.updateAppWidget(id, views(ctx, newOptions))
    }
}

/** Quick-settings tile: one tap connects/disconnects the main favourite. */
class FavTileService : TileService() {
    companion object {
        fun refresh(ctx: Context) {
            try { TileService.requestListeningState(ctx, ComponentName(ctx, FavTileService::class.java)) } catch (_: Throwable) {}
        }

        fun tileDevice(ctx: Context): BluetoothDevice? {
            val chosen = Store.settings(ctx).tileDevice
            if (chosen.isNotEmpty()) Bt.bonded(ctx).firstOrNull { it.address == chosen }?.let { return it }
            return favourites(ctx).firstOrNull()
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        Bt.initProxies(this)
        update()
    }

    @Suppress("DEPRECATION")
    override fun onClick() {
        super.onClick()
        val d = tileDevice(this)
        if (d == null) {
            val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivityAndCollapse(i)
            return
        }
        toggleDevice(this, d.address)
        qsTile?.let { it.state = Tile.STATE_UNAVAILABLE; it.subtitle = "רגע…"; it.updateTile() }
        android.os.Handler(mainLooper).postDelayed({ update() }, 4000)
    }

    private fun update() {
        val t = qsTile ?: return
        val d = tileDevice(this)
        val on = Bt.isOn(this)
        t.icon = Icon.createWithResource(this, R.drawable.ic_bt)
        if (d == null) {
            t.label = "בלוטות'"; t.subtitle = "בחר מועדף"; t.state = Tile.STATE_INACTIVE
        } else {
            val connected = on && Bt.isConnected(d)
            t.label = Bt.displayName(this, d)
            t.subtitle = when { !on -> "כבוי"; connected -> "מחובר"; else -> "מנותק" }
            t.state = if (connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        }
        t.updateTile()
    }
}
