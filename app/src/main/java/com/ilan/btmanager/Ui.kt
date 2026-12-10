@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.ilan.btmanager

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings as SysSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val Blue = Color(0xFF2F6BFF)
private val Ink = Color(0xFF1C2433)
private val Muted = Color(0xFF6B7485)
private val Green = Color(0xFF1FA463)
private val Bg = Color(0xFFF2F4F8)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(primary = Blue, background = Bg, surface = Color.White, onSurface = Ink),
        content = content
    )
}

/** One paired device as the screens see it. */
data class DevView(
    val device: BluetoothDevice,
    val cfg: DevCfg,
    val name: String,
    val realName: String,
    val cat: Cat,
    val connected: Boolean,
    val battery: Int,
)

fun loadDevices(ctx: Context): List<DevView> {
    val on = Bt.isOn(ctx)
    return Bt.bonded(ctx).map { d ->
        val cfg = Store.get(ctx, d.address)
        val connected = on && Bt.isConnected(d)
        DevView(d, cfg, cfg.alias.ifBlank { Bt.name(d) }, Bt.name(d), cfg.cat ?: Bt.guessCat(d),
            connected, if (connected) Bt.battery(d) else -1)
    }.sortedWith(compareBy({ !it.connected }, { it.cfg.priority }, { it.name }))
}

/** Re-reads devices whenever the store changes, plus every few seconds while visible. */
@Composable
fun rememberDevices(ctx: Context): Pair<Boolean, List<DevView>> {
    val v by Store.version.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(4000); tick++ } }
    return remember(v, tick) { Bt.isOn(ctx) to loadDevices(ctx) }
}

// ───────────────────────────── home ─────────────────────────────

@Composable
fun HomeScreen(act: MainActivity, onOpen: (String) -> Unit) {
    val (on, devices) = rememberDevices(act)
    var showHidden by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize().background(Bg).statusBarsPadding().navigationBarsPadding(),
        contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("הבלוטות' שלי", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
                IconButton(onClick = { if (act.scanning) act.stopScan() else act.startScan() }, enabled = on) {
                    Icon(Icons.Default.Search, "חיפוש מכשירים חדשים", tint = if (on) Ink else Muted)
                }
                IconButton(onClick = { onOpen("map") }) { Icon(Icons.Default.LocationOn, "איפה המכשירים", tint = Ink) }
                IconButton(onClick = { onOpen("settings") }) { Icon(Icons.Default.Settings, "הגדרות", tint = Ink) }
            }
        }
        item { PowerCard(act, on) }

        val modes = Modes.all(act)
        if (devices.isNotEmpty() && Store.settings(act).showModes) {
            item { SectionTitle("מצבים") }
            item { ModesRow(act, modes, onOpen) }
        }

        if (on && (act.scanning || act.found.isNotEmpty() || act.scanHint.isNotEmpty())) {
            item { SectionTitle("מכשירים חדשים בסביבה") }
            if (act.scanning) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (act.scanHint.isNotEmpty()) item { Text(act.scanHint, color = Muted, fontSize = 13.sp) }
            items(act.found.toList(), key = { "new" + it.address }) { d -> NewDeviceRow(act, d) }
        }

        val visible = devices.filter { !it.cfg.hidden }
        val favs = visible.filter { it.cfg.favorite }.sortedWith(compareBy({ it.cfg.favOrder }, { it.name }))
        if (favs.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SectionTitle("מועדפים") }
                    if (favs.size > 1) TextButton(onClick = { onOpen("reorder") }) { Text("סידור ☰", fontSize = 13.sp) }
                }
            }
            items(favs.chunked(3), key = { row -> "fav" + row.joinToString { it.device.address } }) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { FavCard(act, it, on, Modifier.weight(1f)) { onOpen("edit:" + it.device.address) } }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            item { Text("הקשה: חבר / נתק · לחיצה ארוכה: הגדרות המכשיר", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp)) }
        } else if (devices.isNotEmpty()) {
            // No favourites yet: suggest some from the phone's paired list (connected first, then car and audio)
            val suggest = visible.sortedWith(compareBy({ !it.connected }, { if (it.cat == Cat.CAR || it.cat == Cat.AUDIO) 0 else 1 }, { it.name })).take(4)
            item { SectionTitle("הצעות למועדפים") }
            item {
                Text("מכשירים מהרשימה של הטלפון. מועדפים מופיעים למעלה, בווידג'ט ובאריח.", color = Muted, fontSize = 13.sp)
            }
            items(suggest, key = { "sug" + it.device.address }) { d ->
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF8E6))) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(d.cat, d.connected)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(d.name, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            StatusLine(d, on)
                        }
                        Button(onClick = { Store.put(act, d.cfg.copy(favorite = true)) }, contentPadding = PaddingValues(12.dp, 0.dp)) { Text("⭐ הוסף") }
                    }
                }
            }
        }

        Cat.values().forEach { cat ->
            val group = visible.filter { !it.cfg.favorite && it.cat == cat }
            if (group.isNotEmpty()) {
                item { SectionTitle(cat.emoji + "  " + cat.label) }
                items(group, key = { it.device.address }) { DeviceRow(act, it, on) { onOpen("edit:" + it.device.address) } }
            }
        }

        val hidden = devices.filter { it.cfg.hidden }
        if (hidden.isNotEmpty()) {
            item {
                TextButton(onClick = { showHidden = !showHidden }) {
                    Text((if (showHidden) "הסתר " else "הצג ") + "מכשירים מוסתרים (${hidden.size})", color = Muted)
                }
            }
            if (showHidden) items(hidden, key = { "h" + it.device.address }) {
                DeviceRow(act, it, on) { onOpen("edit:" + it.device.address) }
            }
        }

        if (devices.isEmpty() && on) item {
            if (Bt.lastError.isNotEmpty() || !Bt.hasNearby(act)) {
                Panel("⚠️ הטלפון לא נותן לקרוא את רשימת המכשירים") {
                    Text("צריך לאשר את ההרשאה 'מכשירים בקרבת מקום'.", color = Ink, fontSize = 14.sp)
                    Text("מצב ההרשאה: " + (if (Bt.hasNearby(act)) "מאושרת" else "לא מאושרת"), color = Muted, fontSize = 12.sp)
                    if (Bt.lastError.isNotEmpty()) Text("פרטים: " + Bt.lastError, color = Muted, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { act.requestNearby() }) { Text("אשר הרשאה") }
                        OutlinedButton(onClick = {
                            try {
                                act.startActivity(Intent(SysSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + act.packageName)))
                                toast(act, "הרשאות ← מכשירים בקרבת מקום ← אפשר")
                            } catch (_: Throwable) {}
                        }) { Text("פרטי יישום") }
                    }
                }
            } else Text("אין מכשירים מצומדים עדיין. הקש על 🔍 כדי לחפש מכשירים בסביבה.", color = Muted)
        }
    }
}

@Composable
fun SectionTitle(t: String) {
    Text(t, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Muted, modifier = Modifier.padding(top = 8.dp, start = 4.dp))
}

@Composable
fun PowerCard(ctx: Context, on: Boolean) {
    Card(colors = CardDefaults.cardColors(containerColor = if (on) Color.White else Color(0xFFFFF4E5)),
        shape = RoundedCornerShape(20.dp)) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("בלוטות'", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink)
                Text(if (on) "פועל" else "כבוי – הדלק כדי להתחבר", color = Muted, fontSize = 13.sp)
            }
            Switch(checked = on, onCheckedChange = { want ->
                if (!Bt.setPower(ctx, want) && want) {
                    try { ctx.startActivity(Bt.requestEnableIntent()) } catch (_: Throwable) {}
                }
            })
        }
    }
}

@Composable
fun StatusLine(d: DevView, on: Boolean) {
    val (txt, color) = when {
        !on -> "בלוטות' כבוי" to Muted
        d.connected && d.battery >= 0 -> "מחובר · 🔋 ${d.battery}%" to Green
        d.connected -> "מחובר" to Green
        d.cfg.lastTime > 0 -> "לא מחובר · התנתק " + whenText(d.cfg.lastTime) to Muted
        else -> "לא מחובר" to Muted
    }
    Text(txt, color = color, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Avatar(cat: Cat, connected: Boolean, size: Int = 44) {
    Box(Modifier.size(size.dp).background(if (connected) Blue.copy(alpha = 0.14f) else Color(0xFFEEF1F6), CircleShape),
        contentAlignment = Alignment.Center) { Text(cat.emoji, fontSize = (size / 2).sp) }
}

@Composable
fun ConnectButton(ctx: Context, d: DevView, on: Boolean, compact: Boolean = false) {
    val pad = if (compact) PaddingValues(12.dp, 0.dp) else ButtonDefaults.ContentPadding
    if (d.connected) OutlinedButton(onClick = { toggleDevice(ctx, d.device.address) }, contentPadding = pad) { Text("נתק") }
    else Button(onClick = { toggleDevice(ctx, d.device.address) }, contentPadding = pad) { Text(if (on) "חבר" else "הדלק וחבר") }
}

@Composable
fun FavCard(ctx: Context, d: DevView, on: Boolean, modifier: Modifier, onEdit: () -> Unit) {
    // Compact tile: tap = connect/disconnect, long-press = device settings
    Card(modifier.combinedClickable(onClick = { toggleDevice(ctx, d.device.address) }, onLongClick = onEdit),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = if (d.connected) Color(0xFFDCE7FF) else Color.White)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                Avatar(d.cat, d.connected, 34)
                if (d.cfg.autoConnect) Text("⚡", fontSize = 11.sp, modifier = Modifier.align(Alignment.BottomEnd))
            }
            Spacer(Modifier.height(4.dp))
            Text(d.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val (txt, color) = when {
                !on -> "כבוי" to Muted
                d.connected && d.battery >= 0 -> "מחובר · ${d.battery}%" to Green
                d.connected -> "מחובר" to Green
                else -> "הקש לחיבור" to Muted
            }
            Text(txt, color = color, fontSize = 11.sp, maxLines = 1)
        }
    }
}

@Composable
fun DeviceRow(ctx: Context, d: DevView, on: Boolean, onEdit: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable { onEdit() }, shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(d.cat, d.connected, 34)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                StatusLine(d, on)
            }
            Text("☆", fontSize = 22.sp, color = Muted,
                modifier = Modifier.padding(horizontal = 8.dp).clickable { Store.put(ctx, d.cfg.copy(favorite = true)) })
            ConnectButton(ctx, d, on, compact = true)
        }
    }
}

@Composable
fun NewDeviceRow(act: MainActivity, d: BluetoothDevice) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFEFFAF3))) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(Bt.guessCat(d), false)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(Bt.name(d), fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("חדש · לא מצומד", color = Muted, fontSize = 13.sp)
            }
            Button(onClick = {
                act.stopScan()
                if (Bt.pair(d)) toast(act, "מצמד… אשר בחלון שייפתח") else toast(act, "הצימוד לא התחיל")
            }, contentPadding = PaddingValues(12.dp, 0.dp)) { Text("צמד") }
        }
    }
}

// ───────────────────────────── edit device ─────────────────────────────

@Composable
fun EditScreen(act: MainActivity, address: String, onBack: () -> Unit, onOpen: (String) -> Unit = {}) {
    val v by Store.version.collectAsState()
    val d = remember(address) { Bt.device(act, address) }
    if (d == null) { LaunchedEffect(Unit) { onBack() }; return }
    val cfg = remember(v) { Store.get(act, address) }
    fun save(c: DevCfg) = Store.put(act, c)
    var alias by remember(address) { mutableStateOf(cfg.alias) }
    var pickApp by remember { mutableStateOf(false) }
    var confirmUnpair by remember { mutableStateOf(false) }
    val guessed = remember(address) { Bt.guessCat(d) }

    Column(Modifier.fillMaxSize().background(Bg).statusBarsPadding().navigationBarsPadding()
        .verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (alias != cfg.alias) save(cfg.copy(alias = alias.trim())); onBack() }) {
                Icon(Icons.Default.ArrowBack, "חזרה", tint = Ink)
            }
            Text(cfg.alias.ifBlank { Bt.name(d) }, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }

        Panel("שם ותצוגה") {
            OutlinedTextField(alias, { alias = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("כינוי (שם המכשיר: ${Bt.name(d)})") })
            if (alias.trim() != cfg.alias) TextButton(onClick = { save(cfg.copy(alias = alias.trim())) }) { Text("שמור כינוי") }
            Text("קבוצה", color = Muted, fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Cat.values().forEach { c ->
                    FilterChip(selected = (cfg.cat ?: guessed) == c, onClick = { save(cfg.copy(cat = c)) },
                        label = { Text(c.emoji + " " + c.label) })
                }
            }
            SwitchRow("⭐ מועדף", "מופיע למעלה, בווידג'ט ובאריח", cfg.favorite) { save(cfg.copy(favorite = it)) }
            SwitchRow("הסתר מהרשימה", "המכשיר נשאר מצומד", cfg.hidden) { save(cfg.copy(hidden = it)) }
        }

        Panel("⚡ חיבור אוטומטי") {
            SwitchRow("חבר אוטומטית", "כשהבלוטות' נדלק, אם אין מכשיר אחר מאותה קבוצה מחובר", cfg.autoConnect) {
                save(cfg.copy(autoConnect = it))
            }
            if (cfg.autoConnect) {
                Text("עדיפות בתוך הקבוצה (1 = ראשון)", color = Muted, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..5).forEach { p -> FilterChip(selected = cfg.priority == p, onClick = { save(cfg.copy(priority = p)) }, label = { Text("$p") }) }
                }
            }
        }

        Panel("כשהמכשיר מתחבר") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("פתח אפליקציה", color = Ink, fontSize = 15.sp)
                    Text(if (cfg.onConnectApp.isEmpty()) "ללא" else Rules.appLabel(act, cfg.onConnectApp), color = Muted, fontSize = 13.sp)
                }
                if (cfg.onConnectApp.isNotEmpty()) TextButton(onClick = { save(cfg.copy(onConnectApp = "")) }) { Text("בטל") }
                OutlinedButton(onClick = { pickApp = true }) { Text("בחר") }
            }
            if (cfg.onConnectApp.isNotEmpty() && !SysSettings.canDrawOverlays(act)) {
                Text("כדי שהאפליקציה תיפתח לבד צריך לאשר 'הצגה מעל אפליקציות אחרות' בהגדרות. בלי זה תופיע התראה שפותחת אותה בהקשה.",
                    color = Color(0xFFB26A00), fontSize = 12.sp)
            }
            SwitchRow("קבע עוצמת מדיה", if (cfg.onConnectVolume >= 0) "${cfg.onConnectVolume}%" else "לא משנה", cfg.onConnectVolume >= 0) {
                save(cfg.copy(onConnectVolume = if (it) 50 else -1))
            }
            if (cfg.onConnectVolume >= 0) {
                var vol by remember(cfg.onConnectVolume) { mutableStateOf(cfg.onConnectVolume.toFloat()) }
                Slider(vol, { vol = it }, valueRange = 0f..100f, steps = 19,
                    onValueChangeFinished = { save(cfg.copy(onConnectVolume = vol.toInt())) })
            }
            SwitchRow("התראה בחיבור", null, cfg.notifyConnect) { save(cfg.copy(notifyConnect = it)) }
        }

        Panel("כשהמכשיר מתנתק") {
            SwitchRow("התראה בניתוק", "למשל: השעון או האוזניות התנתקו", cfg.notifyDisconnect) { save(cfg.copy(notifyDisconnect = it)) }
        }

        LastSeenPanel(act, cfg, cfg.alias.ifBlank { Bt.name(d) }) { onOpen("map") }

        Panel("עוד") {
            Text("כתובת: ${d.address}", color = Muted, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { try { act.startActivity(Bt.settingsIntent()) } catch (_: Throwable) {} }) { Text("הגדרות המערכת") }
                OutlinedButton(onClick = { confirmUnpair = true },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFD33A3A))) { Text("בטל צימוד") }
            }
        }
    }

    if (pickApp) AppPicker(act, onDismiss = { pickApp = false }) { pkg -> save(cfg.copy(onConnectApp = pkg)); pickApp = false }

    if (confirmUnpair) AlertDialog(
        onDismissRequest = { confirmUnpair = false },
        title = { Text("לבטל את הצימוד?") },
        text = { Text("${cfg.alias.ifBlank { Bt.name(d) }} יימחק מרשימת המכשירים של הטלפון. כדי להשתמש בו שוב תצטרך לצמד אותו מחדש.") },
        confirmButton = {
            TextButton(onClick = {
                confirmUnpair = false
                if (Bt.unpair(d)) { toast(act, "הצימוד בוטל"); onBack() }
                else { toast(act, "לא הצלחתי, פותח את הגדרות המערכת"); try { act.startActivity(Bt.settingsIntent()) } catch (_: Throwable) {} }
            }) { Text("בטל צימוד", color = Color(0xFFD33A3A)) }
        },
        dismissButton = { TextButton(onClick = { confirmUnpair = false }) { Text("השאר") } }
    )
}

@Composable
fun Panel(title: String, content: @Composable () -> Unit) {
    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Ink)
            content()
        }
    }
}

@Composable
fun SwitchRow(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Ink, fontSize = 15.sp)
            if (sub != null) Text(sub, color = Muted, fontSize = 12.sp)
        }
        Switch(checked, onChange)
    }
}

data class AppEntry(val pkg: String, val label: String)

@Composable
fun AppPicker(ctx: Context, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val apps = remember {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(i, 0).map { AppEntry(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .distinctBy { it.pkg }.filter { it.pkg != ctx.packageName }.sortedBy { it.label.lowercase() }
    }
    var q by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("איזו אפליקציה לפתוח?") },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("חיפוש") })
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(apps.filter { q.isBlank() || it.label.contains(q, ignoreCase = true) }, key = { it.pkg }) { a ->
                        Text(a.label, fontSize = 16.sp, color = Ink, modifier = Modifier.fillMaxWidth().clickable { onPick(a.pkg) }.padding(vertical = 10.dp))
                        HorizontalDivider(color = Color(0xFFEEF1F6))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("סגור") } }
    )
}

// ───────────────────────────── settings ─────────────────────────────

@Composable
fun SettingsScreen(act: MainActivity, onBack: () -> Unit) {
    val v by Store.version.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2000); tick++ } }   // permissions may change in system screens
    val s = remember(v) { Store.settings(act) }
    fun save(n: AppSettings) = Store.saveSettings(act, n)
    // favourites first, then the rest of the paired list
    val paired = remember(v) {
        loadDevices(act).filter { !it.cfg.hidden }.sortedWith(compareBy({ !it.cfg.favorite }, { it.cat.ordinal }, { it.name }))
    }

    Column(Modifier.fillMaxSize().background(Bg).statusBarsPadding().navigationBarsPadding()
        .verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "חזרה", tint = Ink) }
            Text("הגדרות", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink)
        }

        Panel("פעולה ברקע") {
            SwitchRow("שירות ברקע", "נדרש לחיבור אוטומטי ולהצעות. מוצגת התראה שקטה קבועה", s.keepService) {
                save(s.copy(keepService = it))
                if (it) WatchService.startIfWanted(act) else WatchService.stop(act)
            }
            SwitchRow("חבר כשהבלוטות' נדלק", null, s.autoOnBtOn) { save(s.copy(autoOnBtOn = it)) }
            SwitchRow("חבר גם כשפותחים את נעילת הטלפון", "כבוי כברירת מחדל: כשהמכשיר לא בסביבה, אנדרואיד מציג 'לא ניתן להתחבר'. אם מופעל, ניסיון אחד לכל מכשיר בחצי שעה", s.autoOnUnlock) { save(s.copy(autoOnUnlock = it)) }
            SwitchRow("הצע מכשירים חדשים בסביבה", "סריקה קצרה אחרי שהבלוטות' נדלק", s.suggestNew) { save(s.copy(suggestNew = it)) }
        }

        Panel("✨ מצבים") {
            SwitchRow("הצג מצבים", "שורת המצבים במסך הראשי ובווידג'ט. כיבוי רק מסתיר אותם, המצבים נשמרים", s.showModes) {
                save(s.copy(showModes = it)); FavWidget.refresh(act)
            }
        }

        Panel("🔋 סוללה חלשה") {
            SwitchRow("התראה כשהסוללה של מכשיר מחובר נחלשת", "התראה אחת בכל ירידה מתחת לסף. רק במכשירים שמדווחים על סוללה", s.lowBattery) {
                save(s.copy(lowBattery = it))
            }
            if (s.lowBattery) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("סף:", color = Muted, fontSize = 13.sp)
                listOf(10, 15, 20, 30).forEach { lv ->
                    FilterChip(selected = s.lowBatteryLevel == lv, onClick = { save(s.copy(lowBatteryLevel = lv)) }, label = { Text("$lv%") })
                }
            }
        }

        Panel("📍 מיקום בניתוק") {
            SwitchRow("שמור איפה כל מכשיר התנתק", "כדי למצוא אוזניות או שעון ששכחת. דורש מיקום 'כל הזמן'", s.saveLocation) {
                save(s.copy(saveLocation = it))
            }
        }

        Panel("אריח בהגדרות המהירות") {
            Text("גרור את האריח 'מועדף בלוטות'' ללוח ההגדרות המהירות. הקשה מחברת או מנתקת, לחיצה ארוכה פותחת את האפליקציה.",
                color = Muted, fontSize = 13.sp)
            Text("בחר את המכשיר לאריח מתוך המכשירים המצומדים בטלפון:", color = Muted, fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = s.tileDevice.isEmpty(), onClick = { save(s.copy(tileDevice = "")); FavTileService.refresh(act) },
                    label = { Text("המועדף הראשון") })
                paired.forEach { d ->
                    FilterChip(selected = s.tileDevice == d.device.address,
                        onClick = { save(s.copy(tileDevice = d.device.address)); FavTileService.refresh(act) },
                        label = { Text((if (d.cfg.favorite) "⭐ " else d.cat.emoji + " ") + d.name) })
                }
            }
        }

        val pm = act.getSystemService(PowerManager::class.java)
        val nm = act.getSystemService(android.app.NotificationManager::class.java)
        val notifOk = remember(tick) { nm.areNotificationsEnabled() }
        val locOk = remember(tick) { act.hasLocation() }
        val bgLoc = remember(tick) {
            act.checkSelfPermission(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        val overlayOk = remember(tick) { SysSettings.canDrawOverlays(act) }
        val batteryOk = remember(tick) { pm.isIgnoringBatteryOptimizations(act.packageName) }
        val nearbyOk = remember(tick) { Bt.hasNearby(act) }
        Panel("הרשאות") {
            PermRow("מכשירים בקרבת מקום", "חובה: קריאת המכשירים המצומדים, חיבור וחיפוש", nearbyOk) { act.requestNearby() }
            PermRow("התראות", "לחיבור/ניתוק ולמכשירים חדשים", notifOk) {
                act.startActivity(Intent(SysSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SysSettings.EXTRA_APP_PACKAGE, act.packageName))
            }
            PermRow("מיקום", "אנדרואיד דורש אותו כדי לחפש מכשירים חדשים", locOk) { act.requestLocation() }
            PermRow("מיקום 'כל הזמן'", "רשות. להצעות מכשירים חדשים גם כשהאפליקציה סגורה. במסך שייפתח בחר 'אפשר כל הזמן'", bgLoc) {
                act.requestBackgroundLocation()
            }
            PermRow("הצגה מעל אפליקציות", "מאפשר לפתוח אפליקציה לבד כשמכשיר מתחבר", overlayOk) {
                act.startActivity(Intent(SysSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + act.packageName)))
            }
            PermRow("ללא הגבלת סוללה", "כדי שהשירות לא ייסגר ברקע", batteryOk) {
                act.startActivity(Intent(SysSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + act.packageName)))
            }
        }

        Panel("טוב לדעת") {
            Text("כפתור 'חבר' מבקש מהטלפון להתחבר ישירות. אם הטלפון חוסם את זה, נפתח מסך הבלוטות' של המערכת ושם מספיקה הקשה אחת.",
                color = Muted, fontSize = 13.sp)
            Text("שעונים (Galaxy Watch, Garmin) מנוהלים בדרך כלל על ידי האפליקציה שלהם, ולכן החיבור הישיר אליהם לא תמיד עובד.",
                color = Muted, fontSize = 13.sp)
            Text("גרסה 1.7", color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
fun PermRow(title: String, sub: String, ok: Boolean, onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "✅" else "⚠️", fontSize = 18.sp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Ink, fontSize = 15.sp)
            Text(sub, color = Muted, fontSize = 12.sp)
        }
        if (!ok) TextButton(onClick = { try { onFix() } catch (_: Throwable) {} }) { Text("אשר") }
    }
}
