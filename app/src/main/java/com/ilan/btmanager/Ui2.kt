@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.ilan.btmanager

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

private val Blue2 = Color(0xFF2F6BFF)
private val Ink2 = Color(0xFF1C2433)
private val Muted2 = Color(0xFF6B7485)
private val Bg2 = Color(0xFFF2F4F8)

@Composable
fun ScreenHeader(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "חזרה", tint = Ink2) }
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ───────────────────────────── modes on the home screen ─────────────────────────────

@Composable
fun ModesRow(act: MainActivity, modes: List<Mode>, onOpen: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        modes.forEach { m ->
            Card(Modifier.combinedClickable(onClick = { ModeRunner.run(act, m, fromUi = true) }, onLongClick = { onOpen("mode:" + m.id) }),
                shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3D6))) {
                Text(m.emoji + "  " + m.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Ink2,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
            }
        }
        Card(Modifier.clickable { onOpen("mode:new") }, shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Text("＋ מצב חדש", fontSize = 14.sp, color = Blue2, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
        }
    }
}

// ───────────────────────────── mode editor ─────────────────────────────

private val MODE_EMOJIS = listOf("🚗", "🏃", "🏠", "🎧", "💼", "🌙", "🎵", "🏋️", "✨")

@Composable
fun ModeEditScreen(act: MainActivity, id: String, onBack: () -> Unit) {
    val existing = remember(id) { if (id == "new") null else Modes.get(act, id) }
    var m by remember(id) { mutableStateOf(existing ?: Mode(id = System.currentTimeMillis().toString())) }
    var pickApp by remember { mutableStateOf(false) }
    val devices = remember { loadDevices(act).filter { !it.cfg.hidden }.sortedWith(compareBy({ it.cat.ordinal }, { it.name })) }

    Column(Modifier.fillMaxSize().background(Bg2).statusBarsPadding().navigationBarsPadding()
        .verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenHeader(if (existing == null) "מצב חדש" else m.emoji + " " + m.name, onBack)

        Panel("שם") {
            OutlinedTextField(m.name, { m = m.copy(name = it) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("למשל: נהיגה, ספורט, בית") })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MODE_EMOJIS.forEach { e -> FilterChip(selected = m.emoji == e, onClick = { m = m.copy(emoji = e) }, label = { Text(e, fontSize = 18.sp) }) }
            }
        }

        Panel("מה קורה למכשירים") {
            Text("לכל מכשיר: לא לגעת, לחבר או לנתק", color = Muted2, fontSize = 13.sp)
            devices.forEach { d ->
                val a = d.device.address
                val state = when { a in m.connect -> 1; a in m.disconnect -> 2; else -> 0 }
                Column(Modifier.padding(vertical = 4.dp)) {
                    Text(d.cat.emoji + " " + d.name, color = Ink2, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("לא לגעת", "חבר", "נתק").forEachIndexed { i, label ->
                            FilterChip(selected = state == i, onClick = {
                                m = m.copy(
                                    connect = if (i == 1) m.connect - a + a else m.connect - a,
                                    disconnect = if (i == 2) m.disconnect - a + a else m.disconnect - a,
                                )
                            }, label = { Text(label) })
                        }
                    }
                }
            }
        }

        Panel("אחרי החיבור") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("פתח אפליקציה", color = Ink2, fontSize = 15.sp)
                    Text(if (m.openApp.isEmpty()) "ללא" else Rules.appLabel(act, m.openApp), color = Muted2, fontSize = 13.sp)
                }
                if (m.openApp.isNotEmpty()) TextButton(onClick = { m = m.copy(openApp = "") }) { Text("בטל") }
                OutlinedButton(onClick = { pickApp = true }) { Text("בחר") }
            }
            SwitchRow("קבע עוצמת מדיה", if (m.volume >= 0) "${m.volume}%" else "לא משנה", m.volume >= 0) {
                m = m.copy(volume = if (it) 50 else -1)
            }
            if (m.volume >= 0) Slider(m.volume.toFloat(), { m = m.copy(volume = it.roundToInt()) }, valueRange = 0f..100f, steps = 19)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                Modes.put(act, m.copy(name = m.name.trim().ifBlank { "מצב" })); onBack()
            }) { Text("שמור") }
            OutlinedButton(onClick = { ModeRunner.run(act, m, fromUi = true) }) { Text("נסה עכשיו") }
            if (existing != null) OutlinedButton(onClick = { Modes.delete(act, m.id); onBack() },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFD33A3A))) { Text("מחק") }
        }
        Text("טיפ: 3 המצבים הראשונים מופיעים גם בווידג'ט.", color = Muted2, fontSize = 12.sp)
    }

    if (pickApp) AppPicker(act, onDismiss = { pickApp = false }) { pkg -> m = m.copy(openApp = pkg); pickApp = false }
}

// ───────────────────────────── reorder favourites (drag) ─────────────────────────────

@Composable
fun ReorderScreen(act: MainActivity, onBack: () -> Unit) {
    val items = remember {
        mutableStateListOf<DevView>().apply {
            addAll(loadDevices(act).filter { it.cfg.favorite }.sortedWith(compareBy({ it.cfg.favOrder }, { it.name })))
        }
    }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val rowPx = with(LocalDensity.current) { 64.dp.toPx() }   // 56dp row + 8dp gap

    fun save() {
        items.forEachIndexed { i, d -> Store.put(act, Store.get(act, d.device.address).copy(favOrder = i)) }
    }
    fun move(from: Int, to: Int) {
        if (to < 0 || to > items.lastIndex || from == to) return
        items.add(to, items.removeAt(from)); save()
    }

    Column(Modifier.fillMaxSize().background(Bg2).statusBarsPadding().navigationBarsPadding()
        .verticalScroll(rememberScrollState()).padding(16.dp)) {
        ScreenHeader("סידור המועדפים", onBack)
        Text("לחיצה ארוכה על שורה וגרירה למעלה או למטה. הסדר נשמר גם לווידג'ט.", color = Muted2, fontSize = 13.sp,
            modifier = Modifier.padding(bottom = 12.dp))
        items.forEachIndexed { index, d ->
            key(d.device.address) {
                val dragged = index == dragIndex
                Row(
                    Modifier.fillMaxWidth().height(56.dp)
                        .zIndex(if (dragged) 1f else 0f)
                        .graphicsLayer { translationY = if (dragged) dragOffset else 0f; if (dragged) { scaleX = 1.03f; scaleY = 1.03f } }
                        .background(if (dragged) Color(0xFFDCE7FF) else Color.White, RoundedCornerShape(14.dp))
                        .pointerInput(d.device.address) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { dragIndex = items.indexOfFirst { it.device.address == d.device.address }; dragOffset = 0f },
                                onDrag = { change, amount ->
                                    change.consume()
                                    if (dragIndex < 0) return@detectDragGesturesAfterLongPress
                                    dragOffset += amount.y
                                    val target = (dragIndex + (dragOffset / rowPx).roundToInt()).coerceIn(0, items.lastIndex)
                                    if (target != dragIndex) {
                                        items.add(target, items.removeAt(dragIndex))
                                        dragOffset -= (target - dragIndex) * rowPx
                                        dragIndex = target
                                    }
                                },
                                onDragEnd = { dragIndex = -1; dragOffset = 0f; save() },
                                onDragCancel = { dragIndex = -1; dragOffset = 0f; save() },
                            )
                        }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("☰", fontSize = 20.sp, color = Muted2)
                    Spacer(Modifier.width(12.dp))
                    Text(d.cat.emoji, fontSize = 20.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(d.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink2, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = { move(index, index - 1) }, enabled = index > 0) { Text("▲") }
                    TextButton(onClick = { move(index, index + 1) }, enabled = index < items.lastIndex) { Text("▼") }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        if (items.isEmpty()) Text("אין עדיין מועדפים.", color = Muted2)
    }
}

// ───────────────────────────── last seen ─────────────────────────────

@Composable
fun LastSeenPanel(act: MainActivity, cfg: DevCfg, name: String, onMap: () -> Unit) {
    Panel("📍 איפה התנתק לאחרונה") {
        if (cfg.lastTime <= 0) {
            Text(if (Store.settings(act).saveLocation) "עוד אין מיקום שמור. הוא יישמר בניתוק הבא." else "שמירת מיקום כבויה בהגדרות.",
                color = Muted2, fontSize = 13.sp)
            if (!LastSeen.hasPermission(act)) TextButton(onClick = { act.requestLocation() }) { Text("אשר הרשאת מיקום") }
        } else {
            Text(whenText(cfg.lastTime) + (if (cfg.lastPlace.isNotBlank()) " · " + cfg.lastPlace else ""), color = Ink2, fontSize = 15.sp)
            Text("דיוק: כ-${cfg.lastAcc.roundToInt()} מ׳", color = Muted2, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { try { act.startActivity(LastSeen.mapIntent(cfg, name)) } catch (_: Throwable) { toast(act, "לא נמצאה אפליקציית מפות") } }) {
                    Text("פתח בגוגל מפות")
                }
                OutlinedButton(onClick = onMap) { Text("כל המכשירים") }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MapScreen(act: MainActivity, onBack: () -> Unit) {
    val v by Store.version.collectAsState()
    val points = remember(v) {
        loadDevices(act).filter { it.cfg.lastTime > 0 }.sortedByDescending { it.cfg.lastTime }
    }
    val json = remember(points) {
        val a = JSONArray()
        points.forEach { d ->
            a.put(JSONObject().put("lat", d.cfg.lastLat).put("lon", d.cfg.lastLon).put("acc", d.cfg.lastAcc.toDouble())
                .put("t", d.cat.emoji + " " + d.name)
                .put("s", whenText(d.cfg.lastTime) + (if (d.cfg.lastPlace.isNotBlank()) " · " + d.cfg.lastPlace else "")))
        }
        a.toString()
    }
    Column(Modifier.fillMaxSize().background(Bg2).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.padding(16.dp, 16.dp, 16.dp, 8.dp)) {
            ScreenHeader("איפה המכשירים", onBack)
            if (points.isEmpty()) Text("עוד אין מיקומים שמורים. בכל ניתוק של מכשיר יישמר המקום שבו התנתק.", color = Muted2, fontSize = 13.sp)
        }
        if (points.isNotEmpty()) {
            AndroidView(factory = { c ->
                WebView(c).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    webViewClient = WebViewClient()
                }
            }, update = { w ->
                w.loadDataWithBaseURL("https://ilanshahaf-droid.github.io/", mapHtml(json), "text/html", "utf-8", null)
            }, modifier = Modifier.fillMaxWidth().weight(1f))
            Column(Modifier.height(190.dp).verticalScroll(rememberScrollState()).padding(12.dp)) {
                points.forEach { d ->
                    Row(Modifier.fillMaxWidth().clickable { try { act.startActivity(LastSeen.mapIntent(d.cfg, d.name)) } catch (_: Throwable) {} }
                        .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(d.cat.emoji, fontSize = 18.sp)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(d.name, color = Ink2, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(whenText(d.cfg.lastTime) + (if (d.cfg.lastPlace.isNotBlank()) " · " + d.cfg.lastPlace else ""),
                                color = Muted2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(if (d.connected) "מחובר עכשיו" else "↗", color = if (d.connected) Color(0xFF1FA463) else Blue2, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun mapHtml(json: String) = """
<!DOCTYPE html><html dir="rtl"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<link rel="stylesheet" href="https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.min.css">
<script src="https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.min.js"></script>
<style>html,body,#m{height:100%;margin:0}.lbl{font:600 13px sans-serif}</style></head>
<body><div id="m"></div><script>
var pts=$json;
var map=L.map('m',{zoomControl:true});
L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19,attribution:'© OpenStreetMap'}).addTo(map);
var b=[];
pts.forEach(function(p){
  L.circle([p.lat,p.lon],{radius:Math.max(p.acc,15),color:'#2F6BFF',weight:1,fillOpacity:.12}).addTo(map);
  L.marker([p.lat,p.lon]).addTo(map).bindPopup('<div class="lbl">'+p.t+'</div>'+p.s);
  b.push([p.lat,p.lon]);
});
if(b.length==1) map.setView(b[0],16); else map.fitBounds(b,{padding:[40,40],maxZoom:16});
</script></body></html>
"""
