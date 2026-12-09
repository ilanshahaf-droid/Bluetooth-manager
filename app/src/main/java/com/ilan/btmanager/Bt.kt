package com.ilan.btmanager

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.provider.Settings
import java.util.concurrent.ConcurrentHashMap

/**
 * Thin layer over the Bluetooth APIs. Several useful calls (connect, disconnect,
 * isConnected, battery) are hidden APIs; they are reached by reflection and every
 * call falls back quietly when the phone refuses.
 */
@SuppressLint("MissingPermission")
object Bt {
    private val proxies = ConcurrentHashMap<Int, BluetoothProfile>()
    private val aclConnected = ConcurrentHashMap.newKeySet<String>()
    val batteryLevels = ConcurrentHashMap<String, Int>()

    fun adapter(ctx: Context): BluetoothAdapter? =
        try { ctx.getSystemService(BluetoothManager::class.java)?.adapter } catch (_: Throwable) { null }

    fun isOn(ctx: Context) = try { adapter(ctx)?.isEnabled == true } catch (_: Throwable) { false }

    /** Turns Bluetooth on/off. Returns false if the phone did not allow it. */
    @Suppress("DEPRECATION")
    fun setPower(ctx: Context, on: Boolean): Boolean = try {
        val a = adapter(ctx)
        if (a == null) false else if (on) a.enable() else a.disable()
    } catch (_: Throwable) { false }

    fun requestEnableIntent() = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    fun settingsIntent() = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Last reason the phone refused a call, shown on screen to help diagnose. */
    @Volatile var lastError = ""

    fun bonded(ctx: Context): List<BluetoothDevice> =
        try {
            val a = adapter(ctx)
            if (a == null) { lastError = "לא נמצא מתאם בלוטות'"; emptyList() }
            else a.bondedDevices?.toList().orEmpty().also { lastError = "" }
        } catch (e: Throwable) { lastError = e.javaClass.simpleName + ": " + (e.message ?: ""); emptyList() }

    /** Android 12+: the "Nearby devices" runtime permissions. */
    fun nearbyPerms(): Array<String> =
        if (android.os.Build.VERSION.SDK_INT >= 31)
            arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.BLUETOOTH_SCAN)
        else emptyArray()

    fun hasNearby(ctx: Context): Boolean = nearbyPerms().all {
        ctx.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    fun device(ctx: Context, address: String): BluetoothDevice? =
        try { adapter(ctx)?.getRemoteDevice(address) } catch (_: Throwable) { null }

    fun name(d: BluetoothDevice): String =
        try { d.name?.takeIf { it.isNotBlank() } ?: d.address } catch (_: Throwable) { d.address }

    fun displayName(ctx: Context, d: BluetoothDevice): String =
        Store.get(ctx, d.address).alias.ifBlank { name(d) }

    /** Ask the system for the A2DP / headset proxies (async; cached for later calls). */
    fun initProxies(ctx: Context) {
        val a = adapter(ctx) ?: return
        for (p in listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET)) {
            if (proxies.containsKey(p)) continue
            try {
                a.getProfileProxy(ctx.applicationContext, object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                        proxies[profile] = proxy; Store.bump()
                    }
                    override fun onServiceDisconnected(profile: Int) { proxies.remove(profile) }
                }, p)
            } catch (_: Throwable) {}
        }
    }

    fun proxiesReady() = proxies.isNotEmpty()

    fun markAcl(address: String, connected: Boolean) {
        if (connected) aclConnected.add(address) else { aclConnected.remove(address); batteryLevels.remove(address) }
    }

    fun isConnected(d: BluetoothDevice): Boolean {
        if (aclConnected.contains(d.address)) return true
        try {
            val r = BluetoothDevice::class.java.getMethod("isConnected").invoke(d)
            if (r == true) return true
        } catch (_: Throwable) {}
        for (p in proxies.values) {
            try { if (p.getConnectionState(d) == BluetoothProfile.STATE_CONNECTED) return true } catch (_: Throwable) {}
        }
        return false
    }

    fun connectedAddresses(ctx: Context): Set<String> =
        bonded(ctx).filter { isConnected(it) }.map { it.address }.toSet()

    /** Battery % if the device reports it, else -1. */
    fun battery(d: BluetoothDevice): Int {
        batteryLevels[d.address]?.let { if (it >= 0) return it }
        return try { (BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(d) as? Int) ?: -1 } catch (_: Throwable) { -1 }
    }

    /** Asks the phone to connect. true = the request was accepted (connection follows a few seconds later). */
    fun connect(d: BluetoothDevice): Boolean = callOnProfiles(d, "connect") || callOnDevice(d, "connect")

    fun disconnect(d: BluetoothDevice): Boolean {
        val ok = callOnProfiles(d, "disconnect") || callOnDevice(d, "disconnect")
        if (ok) markAcl(d.address, false)
        return ok
    }

    fun pair(d: BluetoothDevice): Boolean = try { d.createBond() } catch (_: Throwable) { false }

    fun unpair(d: BluetoothDevice): Boolean = try {
        BluetoothDevice::class.java.getMethod("removeBond").invoke(d) == true
    } catch (_: Throwable) { false }

    private fun callOnProfiles(d: BluetoothDevice, method: String): Boolean {
        var ok = false
        for (p in proxies.values) {
            try {
                val r = p.javaClass.getMethod(method, BluetoothDevice::class.java).invoke(p, d)
                if (r == true) ok = true
            } catch (_: Throwable) {}
        }
        return ok
    }

    private fun callOnDevice(d: BluetoothDevice, method: String): Boolean = try {
        val r = BluetoothDevice::class.java.getMethod(method).invoke(d)
        r == true || r == 0 // BluetoothStatusCodes.SUCCESS = 0
    } catch (_: Throwable) { false }

    /** Best guess of a category from the Bluetooth class and the name. */
    fun guessCat(d: BluetoothDevice): Cat {
        val n = name(d).lowercase()
        if (listOf("watch", "garmin", "vívoactive", "vivoactive", "fenix", "forerunner", "band", "fit").any { n.contains(it) }) return Cat.WATCH
        val cls = try { d.bluetoothClass } catch (_: Throwable) { null }
        if (cls != null) {
            when (cls.deviceClass) {
                BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO, BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE -> return Cat.CAR
            }
            when (cls.majorDeviceClass) {
                BluetoothClass.Device.Major.AUDIO_VIDEO -> return Cat.AUDIO
                BluetoothClass.Device.Major.WEARABLE -> return Cat.WATCH
                BluetoothClass.Device.Major.COMPUTER, BluetoothClass.Device.Major.PERIPHERAL -> return Cat.COMPUTER
            }
        }
        if (listOf("car", "hyundai", "kia", "toyota", "mazda", "skoda", "vw", "sync", "mylink").any { n.contains(it) }) return Cat.CAR
        if (listOf("buds", "pods", "jbl", "headset", "speaker", "sony", "bose", "soundcore").any { n.contains(it) }) return Cat.AUDIO
        return Cat.OTHER
    }

    fun catOf(ctx: Context, d: BluetoothDevice): Cat = Store.get(ctx, d.address).cat ?: guessCat(d)
}
