package com.ilan.btmanager

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

class MainActivity : ComponentActivity() {
    /** Unpaired devices found by the current scan. */
    val found = mutableStateListOf<BluetoothDevice>()
    var scanning by mutableStateOf(false)
    var scanHint by mutableStateOf("")

    private val askNearby = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        Bt.initProxies(this); Store.bump(); FavWidget.refresh(this)
    }

    fun requestNearby() {
        val perms = Bt.nearbyPerms()
        if (perms.isNotEmpty()) try { askNearby.launch(perms) } catch (_: Throwable) {}
    }

    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startScan() else scanHint = "בלי הרשאת מיקום אנדרואיד לא מאפשר לחפש מכשירים חדשים"
    }

    private val askBgLocation = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) openAppDetails()
        Store.bump()
    }

    /** Android 11+: asking for background location opens the app's location screen directly. */
    fun requestBackgroundLocation() {
        if (!hasLocation()) { requestLocation(); return }
        try { askBgLocation.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) } catch (_: Throwable) { openAppDetails() }
    }

    private fun openAppDetails() {
        try {
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:$packageName")))
            toast(this, "הרשאות ← מיקום ← אפשר כל הזמן")
        } catch (_: Throwable) {}
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val d = deviceExtra(i) ?: return
                    val hasName = try { !d.name.isNullOrBlank() } catch (_: Throwable) { false }
                    if (hasName && d.bondState == BluetoothDevice.BOND_NONE && found.none { it.address == d.address }) found.add(d)
                }
                BluetoothAdapter.ACTION_DISCOVERY_STARTED -> scanning = true
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    scanning = false
                    if (found.isEmpty()) scanHint = "לא נמצאו מכשירים חדשים. ודא שהמכשיר במצב צימוד ושהמיקום בטלפון פועל"
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val d = deviceExtra(i)
                    if (d != null && d.bondState == BluetoothDevice.BOND_BONDED) {
                        found.removeAll { it.address == d.address }
                        toast(c, "צומד: " + Bt.name(d))
                    }
                    Store.bump()
                }
                "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED" -> {
                    val d = deviceExtra(i) ?: return
                    BatteryWatch.onLevel(c, d.address, i.getIntExtra("android.bluetooth.device.extra.BATTERY_LEVEL", -1))
                    Store.bump()
                }
                else -> Store.bump()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notif.channels(this)
        if (!Bt.hasNearby(this)) requestNearby()
        Bt.initProxies(this)
        WatchService.startIfWanted(this)
        registerReceiver(receiver, IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED")
        })
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AppTheme {
                    var screen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("home") }
                    BackHandler(enabled = screen != "home") { screen = "home" }
                    when {
                        screen == "settings" -> SettingsScreen(this@MainActivity, onBack = { screen = "home" })
                        screen.startsWith("edit:") -> EditScreen(this@MainActivity, screen.removePrefix("edit:"), onBack = { screen = "home" }, onOpen = { screen = it })
                        screen.startsWith("mode:") -> ModeEditScreen(this@MainActivity, screen.removePrefix("mode:"), onBack = { screen = "home" })
                        screen == "reorder" -> ReorderScreen(this@MainActivity, onBack = { screen = "home" })
                        screen == "map" -> MapScreen(this@MainActivity, onBack = { screen = "home" })
                        else -> HomeScreen(this@MainActivity, onOpen = { screen = it })
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Store.bump()
        FavWidget.refresh(this)
    }

    override fun onDestroy() {
        try { unregisterReceiver(receiver) } catch (_: Throwable) {}
        try { if (scanning) Bt.adapter(this)?.cancelDiscovery() } catch (_: Throwable) {}
        super.onDestroy()
    }

    fun hasLocation() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun requestLocation() = askLocation.launch(Manifest.permission.ACCESS_FINE_LOCATION)

    @Suppress("MissingPermission")
    fun startScan() {
        scanHint = ""
        if (!hasLocation()) { requestLocation(); return }
        val a = Bt.adapter(this) ?: return
        try {
            if (a.isDiscovering) a.cancelDiscovery()
            found.clear()
            if (!a.startDiscovery()) scanHint = "החיפוש לא התחיל. ודא שהבלוטות' והמיקום פועלים"
        } catch (e: Throwable) {
            scanHint = "החיפוש נחסם על ידי הטלפון (" + e.javaClass.simpleName + ": " + (e.message ?: "") + ")"
            if (!Bt.hasNearby(this)) requestNearby()
        }
    }

    @Suppress("MissingPermission")
    fun stopScan() { try { Bt.adapter(this)?.cancelDiscovery() } catch (_: Throwable) {} }
}
