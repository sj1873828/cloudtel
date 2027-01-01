package com.sj1873828.cloudtel

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class App : Application() {
    override fun onCreate() { super.onCreate(); CrashLog.install(this) }
}

private val en = Locale.getDefault().language == "en"
private fun t(es: String, enText: String) = if (en) enText else es
private fun fmtSize(n: Long): String = when {
    n < 1024 -> "$n B"
    n < 1024 * 1024 -> "%.1f KB".format(n / 1024.0)
    n < 1024L * 1024 * 1024 -> "%.1f MB".format(n / 1048576.0)
    else -> "%.2f GB".format(n / 1073741824.0)
}
// Preferencias tipo Fossify (Ángel, 2027-01-01): tema oscuro,
// formato de fecha y 24 horas, cargadas al arrancar y al cambiar.
private var darkTheme = false
private var datePattern = "dd/MM/yyyy"
private var use24h = true
private fun loadUiPrefs(c: android.content.Context) {
    darkTheme = Store.getBool(c, "dark_theme", false)
    datePattern = Store.get(c, "date_format", "dd/MM/yyyy")
    use24h = Store.getBool(c, "use_24h", true)
}
private fun fmtDate(ts: Long): String =
    if (ts <= 0) "" else SimpleDateFormat(
        datePattern + if (use24h) " HH:mm" else " hh:mm a",
        Locale.getDefault()).format(Date(ts))
private fun isHiddenName(name: String) = name.startsWith(".")
// Tema tipo Fossify File Manager (Ángel, 2027-01-01):
// fondo claro, buscador azul claro redondeado, carpetas azules.
private val Blue get() = if (darkTheme) Color(0xFF7FB2E5) else Color(0xFF5B8CC0)
private val FolderBlue get() = if (darkTheme) Color(0xFF6E97C4) else Color(0xFF8FB3D9)
private val Lilac = Color(0xFF9B7EDE)
private val Ink get() = if (darkTheme) Color(0xFFE8F1FA) else Color(0xFF102A43)
private val Muted get() = if (darkTheme) Color(0xFF9DB2C6) else Color(0xFF6B7C8D)
private val CardBg get() = if (darkTheme) Color(0xFF16232F) else Color.White
private val IosBg get() = if (darkTheme) Color(0xFF0D161F) else Color(0xFFFBFDFF)
private val IosSearch get() = if (darkTheme) Color(0xFF1D2E3E) else Color(0xFFDCE9F5)
private val IosSep get() = if (darkTheme) Color(0xFF2A3D4F) else Color(0xFFD8E4F0)
private val FossifyBar get() = if (darkTheme) Color(0xFF14212E) else Color(0xFFE6EFF8)
private val FossifyDialog get() = if (darkTheme) Color(0xFF1B2836) else Color(0xFFEDEAF6)
private val IosGreen = Color(0xFF34C759)
private val LilacBg get() = if (darkTheme) Color(0xFF232038) else Color(0xFFEFF0FE)
private val FolderColors = listOf(Color(0xFF4DA3FF), Color(0xFF9B7EDE),
    Color(0xFF3FBF7F), Color(0xFFFFB84D), Color(0xFFFF7A93))
private fun extOf(n: Node) = n.name.substringAfterLast('.', "").lowercase()
private fun isMedia(n: Node): Boolean {
    val m = n.mimeType ?: ""
    return m.startsWith("image/") || m.startsWith("video/") ||
        extOf(n) in setOf("jpg","jpeg","png","gif","webp","bmp","heic","mp4","mkv",
            "avi","mov","webm","mp3","flac","ogg","wav","m4a")
}
private fun typeLabel(n: Node): String = when {
    n.isDir -> t("Carpeta", "Folder")
    extOf(n) == "pdf" -> "PDF"
    isMedia(n) -> if ((n.mimeType ?: "").startsWith("video") ||
        extOf(n) in setOf("mp4","mkv","avi","mov","webm")) t("Vídeo", "Video")
        else t("Imagen", "Image")
    extOf(n) in setOf("zip","rar","7z","tar","gz") -> t("Comprimido", "Archive")
    extOf(n) in setOf("ppt","pptx","key","odp") -> t("Presentación", "Presentation")
    extOf(n) in setOf("xls","xlsx","csv","ods") -> t("Hoja de cálculo", "Spreadsheet")
    else -> t("Documento", "Document")
}
private fun relDate(ts: Long): String {
    if (ts <= 0) return ""
    val diff = System.currentTimeMillis() - ts
    val min = diff / 60000; val h = min / 60; val d = h / 24
    return when {
        min < 1 -> t("Ahora mismo", "Just now")
        min < 60 -> t("Hace $min min", "$min min ago")
        h < 24 -> t("Hace $h hora" + if (h == 1L) "" else "s",
                    "$h hour" + (if (h == 1L) "" else "s") + " ago")
        d < 30 -> t("Hace $d día" + if (d == 1L) "" else "s",
                    "$d day" + (if (d == 1L) "" else "s") + " ago")
        else -> fmtDate(ts)
    }
}
private fun chatIcon(kind: String) = when (kind) {
    "grupo" -> "group"; "contacto" -> "person"; else -> "channel" }
private fun belongsTo(catalog: Catalog, n: Node, chatId: Long): Boolean {
    if (chatId == 0L) return true
    if (n.sourceChatId == chatId) return true
    if (n.parts.any { it.chatId == chatId }) return true
    var cur = catalog.nodes.find { it.id == n.parentId }
    while (cur != null) {
        if (cur.sourceChatId == chatId) return true
        cur = catalog.nodes.find { it.id == cur.parentId }
    }
    if (n.isDir) {
        fun walk(pid: String): Boolean = catalog.nodes
            .filter { it.parentId == pid }.any { belongsTo(catalog, it, chatId) }
        return walk(n.id)
    }
    return false
}

// Orden natural: partes numéricas por su valor (foto2 antes que foto10).
private fun naturalCompare(a: String, b: String, numeric: Boolean): Int {
    if (!numeric) return a.lowercase().compareTo(b.lowercase())
    var i = 0; var j = 0
    while (i < a.length && j < b.length) {
        if (a[i].isDigit() && b[j].isDigit()) {
            var i2 = i; while (i2 < a.length && a[i2].isDigit()) i2++
            var j2 = j; while (j2 < b.length && b[j2].isDigit()) j2++
            val na = a.substring(i, i2).trimStart('0')
            val nb = b.substring(j, j2).trimStart('0')
            if (na.length != nb.length) return na.length - nb.length
            val c = na.compareTo(nb); if (c != 0) return c
            i = i2; j = j2
        } else {
            val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
            if (c != 0) return c
            i++; j++
        }
    }
    return (a.length - i) - (b.length - j)
}

// Iconos estilo iOS / SF Symbols: trazo fino redondeado dibujado en Compose.
@Composable
private fun SfIcon(kind: String, tint: Color = Blue, size: Int = 24) {
    Canvas(Modifier.size(size.dp)) {
        val w = this.size.width; val h = this.size.height
        val sw = w * 0.085f
        val st = Stroke(sw, cap = StrokeCap.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(tint, Offset(w * x1, h * y1), Offset(w * x2, h * y2), sw, StrokeCap.Round)
        fun circle(cx: Float, cy: Float, r: Float, fill: Boolean = false) =
            if (fill) drawCircle(tint, w * r, Offset(w * cx, h * cy))
            else drawCircle(tint, w * r, Offset(w * cx, h * cy), style = st)
        fun rrect(x: Float, y: Float, rw: Float, rh: Float, rad: Float, fill: Boolean = false) =
            if (fill) drawRoundRect(tint, Offset(w * x, h * y), Size(w * rw, h * rh),
                CornerRadius(w * rad, w * rad))
            else drawRoundRect(tint, Offset(w * x, h * y), Size(w * rw, h * rh),
                CornerRadius(w * rad, w * rad), style = st)
        fun path(close: Boolean = false, fill: Boolean = false, block: Path.() -> Unit) {
            val pa = Path(); pa.block(); if (close) pa.close()
            if (fill) drawPath(pa, tint) else drawPath(pa, tint, style = st)
        }
        when (kind) {
            "home" -> { path { moveTo(w*.18f,h*.48f); lineTo(w*.5f,h*.18f); lineTo(w*.82f,h*.48f) }
                path { moveTo(w*.28f,h*.42f); lineTo(w*.28f,h*.82f); lineTo(w*.72f,h*.82f); lineTo(w*.72f,h*.42f) } }
            "folder" -> path(close = true) { moveTo(w*.14f,h*.30f); lineTo(w*.42f,h*.30f)
                lineTo(w*.52f,h*.42f); lineTo(w*.86f,h*.42f); lineTo(w*.86f,h*.78f)
                lineTo(w*.14f,h*.78f) }
            "star" -> path(close = true) { for (i in 0..9) {
                    val ang = -Math.PI/2 + i * Math.PI/5
                    val r = if (i % 2 == 0) .36 else .16
                    val x = w*(.5 + r*Math.cos(ang)).toFloat()
                    val y = h*(.52 + r*Math.sin(ang)).toFloat()
                    if (i == 0) moveTo(x,y) else lineTo(x,y) } }
            "person" -> { circle(.5f,.34f,.17f)
                path { moveTo(w*.22f,h*.86f); quadraticTo(w*.5f,h*.52f,w*.78f,h*.86f) } }
            "group" -> { circle(.38f,.36f,.15f); circle(.68f,.40f,.12f)
                path { moveTo(w*.14f,h*.84f); quadraticTo(w*.38f,h*.56f,w*.62f,h*.84f) }
                path { moveTo(w*.62f,h*.84f); quadraticTo(w*.72f,h*.62f,w*.88f,h*.84f) } }
            "channel" -> { path(close = true) { moveTo(w*.16f,h*.44f); lineTo(w*.62f,h*.26f)
                    lineTo(w*.62f,h*.74f); lineTo(w*.16f,h*.60f) }
                line(.30f,.62f,.36f,.86f); path { moveTo(w*.74f,h*.38f)
                    quadraticTo(w*.86f,h*.5f,w*.74f,h*.62f) } }
            "search" -> { circle(.44f,.44f,.26f); line(.63f,.63f,.84f,.84f) }
            "plus" -> { line(.5f,.22f,.5f,.78f); line(.22f,.5f,.78f,.5f) }
            "dots" -> { circle(.5f,.24f,.055f,true); circle(.5f,.5f,.055f,true); circle(.5f,.76f,.055f,true) }
            "chevron" -> path { moveTo(w*.38f,h*.24f); lineTo(w*.64f,h*.5f); lineTo(w*.38f,h*.76f) }
            "chevdown" -> path { moveTo(w*.24f,h*.38f); lineTo(w*.5f,h*.64f); lineTo(w*.76f,h*.38f) }
            "cloud" -> { circle(.38f,.58f,.20f); circle(.58f,.46f,.24f)
                line(.20f,.74f,.82f,.74f) }
            "doc" -> { rrect(.26f,.14f,.48f,.72f,.08f); line(.38f,.38f,.62f,.38f); line(.38f,.52f,.62f,.52f) }
            "image" -> { rrect(.16f,.20f,.68f,.60f,.10f); circle(.36f,.40f,.07f,true)
                path { moveTo(w*.20f,h*.74f); lineTo(w*.44f,h*.52f); lineTo(w*.60f,h*.66f)
                    lineTo(w*.70f,h*.58f); lineTo(w*.82f,h*.72f) } }
            "video" -> { rrect(.14f,.26f,.56f,.48f,.10f)
                path(close = true) { moveTo(w*.70f,h*.44f); lineTo(w*.88f,h*.32f)
                    lineTo(w*.88f,h*.68f); lineTo(w*.70f,h*.56f) } }
            "audio" -> { line(.62f,.18f,.62f,.68f); line(.62f,.18f,.84f,.26f)
                circle(.50f,.72f,.13f); circle(.72f,.80f,.13f) }
            "pdf" -> { rrect(.26f,.14f,.48f,.72f,.08f); line(.38f,.62f,.62f,.62f); line(.38f,.74f,.56f,.74f) }
            "sheet" -> { rrect(.20f,.16f,.60f,.68f,.08f); line(.20f,.38f,.80f,.38f)
                line(.20f,.60f,.80f,.60f); line(.50f,.16f,.50f,.84f) }
            "archive" -> { rrect(.18f,.24f,.64f,.56f,.08f); line(.18f,.42f,.82f,.42f); line(.42f,.58f,.58f,.58f) }
            "share" -> { line(.5f,.62f,.5f,.16f)
                path { moveTo(w*.34f,h*.32f); lineTo(w*.5f,h*.16f); lineTo(w*.66f,h*.32f) }
                path { moveTo(w*.24f,h*.52f); lineTo(w*.24f,h*.84f); lineTo(w*.76f,h*.84f); lineTo(w*.76f,h*.52f) } }
            "trash" -> { line(.20f,.28f,.80f,.28f); line(.42f,.28f,.42f,.18f); line(.58f,.28f,.58f,.18f)
                path { moveTo(w*.28f,h*.28f); lineTo(w*.34f,h*.84f); lineTo(w*.66f,h*.84f); lineTo(w*.72f,h*.28f) } }
            "lock" -> { rrect(.24f,.44f,.52f,.40f,.10f)
                path { moveTo(w*.36f,h*.44f); quadraticTo(w*.5f,h*.14f,w*.64f,h*.44f) }
                circle(.5f,.64f,.055f,true) }
            "sync" -> {
                // Dos flechas circulares opuestas, bien redondas.
                drawArc(tint, -70f, 190f, false, Offset(w*.18f,h*.18f),
                    Size(w*.64f,h*.64f), style = st)
                drawArc(tint, 110f, 190f, false, Offset(w*.18f,h*.18f),
                    Size(w*.64f,h*.64f), style = st)
                path(close = true, fill = true) {
                    moveTo(w*.74f,h*.10f); lineTo(w*.88f,h*.30f)
                    lineTo(w*.64f,h*.32f) }
                path(close = true, fill = true) {
                    moveTo(w*.26f,h*.90f); lineTo(w*.12f,h*.70f)
                    lineTo(w*.36f,h*.68f) }
            }
            "list" -> { line(.30f,.30f,.82f,.30f); line(.30f,.5f,.82f,.5f); line(.30f,.70f,.82f,.70f)
                circle(.18f,.30f,.04f,true); circle(.18f,.5f,.04f,true); circle(.18f,.70f,.04f,true) }
            "grid" -> { rrect(.18f,.18f,.28f,.28f,.07f); rrect(.54f,.18f,.28f,.28f,.07f)
                rrect(.18f,.54f,.28f,.28f,.07f); rrect(.54f,.54f,.28f,.28f,.07f) }
            "clock" -> { circle(.5f,.5f,.34f); line(.5f,.5f,.5f,.32f); line(.5f,.5f,.66f,.58f) }
            "sort" -> { line(.18f,.30f,.82f,.30f); line(.18f,.52f,.64f,.52f); line(.18f,.74f,.46f,.74f) }
            "storage" -> { rrect(.18f,.20f,.64f,.20f,.08f); rrect(.18f,.46f,.64f,.20f,.08f)
                rrect(.18f,.72f,.64f,.14f,.07f) }
            "check" -> path { moveTo(w*.22f,h*.54f); lineTo(w*.42f,h*.74f); lineTo(w*.80f,h*.28f) }
            "eye" -> { path { moveTo(w*.14f,h*.5f); quadraticTo(w*.5f,h*.16f,w*.86f,h*.5f)
                    quadraticTo(w*.5f,h*.84f,w*.14f,h*.5f) }
                circle(.5f,.5f,.13f) }
            "play" -> path(close = true, fill = true) {
                moveTo(w*.30f,h*.20f); lineTo(w*.82f,h*.5f); lineTo(w*.30f,h*.80f) }
            "pause" -> { rrect(.28f,.20f,.16f,.60f,.05f,true)
                rrect(.56f,.20f,.16f,.60f,.05f,true) }
            "next" -> { path(close = true, fill = true) {
                    moveTo(w*.18f,h*.22f); lineTo(w*.62f,h*.5f); lineTo(w*.18f,h*.78f) }
                rrect(.68f,.20f,.14f,.60f,.05f,true) }
            "prev" -> { path(close = true, fill = true) {
                    moveTo(w*.82f,h*.22f); lineTo(w*.38f,h*.5f); lineTo(w*.82f,h*.78f) }
                rrect(.18f,.20f,.14f,.60f,.05f,true) }
            "chevdown2" -> path { moveTo(w*.24f,h*.38f); lineTo(w*.5f,h*.64f); lineTo(w*.76f,h*.38f) }
            "eyeoff" -> { path { moveTo(w*.14f,h*.5f); quadraticTo(w*.5f,h*.16f,w*.86f,h*.5f)
                    quadraticTo(w*.5f,h*.84f,w*.14f,h*.5f) }
                circle(.5f,.5f,.13f); line(.22f,.82f,.78f,.18f) }
            else -> circle(.5f,.5f,.30f)
        }
    }
}
private fun kindFor(n: Node): String {
    if (n.isDir) return "folder"
    return when (extOf(n)) {
        "jpg","jpeg","png","gif","webp","bmp","heic" -> "image"
        "mp4","mkv","avi","mov","webm" -> "video"
        "mp3","flac","ogg","wav","m4a" -> "audio"
        "pdf" -> "pdf"
        "zip","rar","7z","tar","gz" -> "archive"
        "xls","xlsx","csv","ods" -> "sheet"
        else -> "doc"
    }
}
private fun isAudio(n: Node): Boolean {
    val m = n.mimeType ?: ""
    return m.startsWith("audio/") || extOf(n) in
        setOf("mp3","flac","ogg","opus","wav","m4a","aac","wma","aiff")
}
private fun isVideo(n: Node): Boolean {
    val m = n.mimeType ?: ""
    return m.startsWith("video/") || extOf(n) in
        setOf("mp4","mkv","avi","mov","webm","m4v","ts","mpg","mpeg","3gp")
}
private fun isPlayable(n: Node) = !n.isDir && (isAudio(n) || isVideo(n))
private fun isImage(n: Node): Boolean {
    val m = n.mimeType ?: ""
    return m.startsWith("image/") || extOf(n) in
        setOf("jpg","jpeg","png","gif","webp","bmp","heic","heif","avif")
}
private fun fmtTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
           else "%d:%02d".format(s / 60, s % 60)
}
// Pellizcar o alejar dos dedos: iconos/miniaturas más
// grandes o más pequeños (Ángel, 2027-01-01). Solo actúa
// con dos dedos, sin bloquear el scroll de uno.
private fun Modifier.pinchZoom(onZoom: (Float) -> Unit): Modifier =
    pointerInput(Unit) {
        awaitPointerEventScope {
            var prev = 0f
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pressed = event.changes.filter { it.pressed }
                if (pressed.size >= 2) {
                    val dist = (pressed[0].position - pressed[1].position)
                        .getDistance()
                    if (prev > 0f && dist > 0f) {
                        onZoom(dist / prev)
                        pressed.forEach { it.consume() }
                    }
                    prev = dist
                } else prev = 0f
            }
        }
    }

// Campo de contraseña con ojo 👁 para verla al hacer clic.
@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit,
                          label: String) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(value, onChange, label = { Text(label) },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None
            else PasswordVisualTransformation(),
        trailingIcon = {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(50))
                .clickable { visible = !visible },
                contentAlignment = Alignment.Center) {
                SfIcon(if (visible) "eyeoff" else "eye", Blue, 22)
            }
        },
        modifier = Modifier.fillMaxWidth())
}

// Miniatura/portada como en Fossify: imagen, fotograma de
// vídeo o portada de audio; si aún no hay, el icono de tipo.
@Composable
private fun NodeThumb(n: Node, modifier: Modifier, iconSize: Int = 52) {
    val ctx = LocalContext.current
    var bmp by remember(n.id, n.preview) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(n.id, n.preview) {
        if (!n.isDir && (isImage(n) || isVideo(n) || isAudio(n))) {
            bmp = withContext(Dispatchers.IO) {
                Service.previewBitmap(ctx, n) }
        }
    }
    val b = bmp
    if (b != null) {
        Image(b.asImageBitmap(), contentDescription = n.name,
            modifier = modifier.clip(RoundedCornerShape(10.dp)),
            contentScale = ContentScale.Crop)
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            NodeIcon(n, iconSize)
        }
    }
}

// Reproductor grande: vídeo a pantalla completa y audio con
// portada grande, pausa, adelante y atrás (Ángel, 2027-01-01).
// El mini reproductor vive en Root, encima de las pestañas.
@Composable
private fun FullPlayer(
    node: Node, player: ExoPlayer?, playing: Boolean,
    position: Long, duration: Long, error: String,
    onToggle: () -> Unit, onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onPrev: () -> Unit, onNext: () -> Unit,
    onMinimize: () -> Unit, onClose: () -> Unit
) {
    val ctx = LocalContext.current
    val video = isVideo(node)
    DisposableEffect(video) {
        val activity = ctx as? Activity
        val controller = if (video) activity?.let {
            WindowCompat.getInsetsController(it.window, it.window.decorView)
        } else null
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    BackHandler { if (video) onClose() else onMinimize() }
    Box(Modifier.fillMaxSize()
        .background(if (video) Color.Black else IosBg)) {
        if (video) {
            AndroidView(factory = { c ->
                PlayerView(c).apply {
                    useController = true
                    setShowNextButton(false); setShowPreviousButton(false)
                    setShowFastForwardButton(true)
                    setShowRewindButton(true)
                }
            }, update = { it.player = player },
                modifier = Modifier.fillMaxSize())
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.align(Alignment.TopCenter)
                    .fillMaxWidth().statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(node.name, color = Color.White,
                    fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f))
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable { onClose() },
                    contentAlignment = Alignment.Center) {
                    Text("✕", color = Color.White, fontSize = 20.sp) }
            }
            if (error.isNotEmpty()) Text("⚠ $error",
                color = Color(0xFFFFB84D),
                modifier = Modifier.align(Alignment.BottomCenter)
                    .navigationBarsPadding().padding(16.dp))
        } else {
            Column(Modifier.fillMaxSize().statusBarsPadding()
                .navigationBarsPadding().padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .padding(vertical = 10.dp)) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(50))
                        .background(IosSearch)
                        .clickable { onMinimize() },
                        contentAlignment = Alignment.Center) {
                        SfIcon("chevdown2", Ink, 24) }
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(50))
                        .background(IosSearch)
                        .clickable { onClose() },
                        contentAlignment = Alignment.Center) {
                        Text("✕", color = Ink, fontSize = 18.sp) }
                }
                Spacer(Modifier.height(12.dp))
                Box(Modifier.size(280.dp)
                    .shadow(10.dp, RoundedCornerShape(18.dp))
                    .clip(RoundedCornerShape(18.dp))
                    .background(LilacBg)
                    .clickable { onMinimize() },
                    contentAlignment = Alignment.Center) {
                    NodeThumb(node, Modifier.fillMaxSize(), 120)
                }
                Spacer(Modifier.height(24.dp))
                Text(node.name, color = Ink, fontSize = 20.sp,
                    fontWeight = FontWeight.Bold, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                Text(t("Audio", "Audio"), color = Muted, fontSize = 14.sp)
                if (error.isNotEmpty()) Text("⚠ $error",
                    color = Color(0xFFC0392B),
                    modifier = Modifier.padding(top = 10.dp))
                Spacer(Modifier.height(18.dp))
                Slider(
                    value = if (duration > 0)
                        (position.toFloat() / duration).coerceIn(0f, 1f)
                        else 0f,
                    onValueChange = { f ->
                        if (duration > 0) onSeekTo((f * duration).toLong()) },
                    colors = SliderDefaults.colors(thumbColor = Blue,
                        activeTrackColor = Blue,
                        inactiveTrackColor = IosSep),
                    modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth()) {
                    Text(fmtTime(position), color = Muted, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    Text(fmtTime(duration), color = Muted, fontSize = 13.sp)
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    modifier = Modifier.fillMaxWidth()) {
                    PlayerButton("prev", 30) { onPrev() }
                    PlayerButton("prev", 24) { onSeekBy(-10_000) }
                    Box(Modifier.size(76.dp)
                        .shadow(8.dp, RoundedCornerShape(50))
                        .clip(RoundedCornerShape(50)).background(Blue)
                        .clickable { onToggle() },
                        contentAlignment = Alignment.Center) {
                        SfIcon(if (playing) "pause" else "play",
                            Color.White, 36) }
                    PlayerButton("next", 24) { onSeekBy(10_000) }
                    PlayerButton("next", 30) { onNext() }
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly) {
                    Text(t("Anterior", "Previous"), color = Muted,
                        fontSize = 11.sp)
                    Text("-10 s", color = Muted, fontSize = 11.sp)
                    Spacer(Modifier.width(60.dp))
                    Text("+10 s", color = Muted, fontSize = 11.sp)
                    Text(t("Siguiente", "Next"), color = Muted,
                        fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun PlayerButton(icon: String, size: Int, onClick: () -> Unit) {
    Box(Modifier.size(56.dp).clip(RoundedCornerShape(50))
        .clickable { onClick() }, contentAlignment = Alignment.Center) {
        SfIcon(icon, Ink, size)
    }
}

@Composable
private fun CloudLogo(size: Int = 44) {
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width; val h = this.size.height
            drawCircle(Blue, w * .30f, Offset(w * .40f, h * .58f))
            drawCircle(Blue, w * .24f, Offset(w * .62f, h * .50f))
            drawRoundRect(Blue, Offset(w * .14f, h * .56f), Size(w * .68f, h * .30f),
                CornerRadius(w * .15f, w * .15f))
            drawCircle(Lilac.copy(alpha = .75f), w * .20f, Offset(w * .72f, h * .68f))
        }
    }
}
@Composable
private fun FolderGlyph(width: Int = 56) {
    Canvas(Modifier.width(width.dp).height((width * 0.78f).toInt().dp)) {
        val w = size.width; val h = size.height
        val path = Path().apply {
            moveTo(w * .02f, h * .22f); lineTo(w * .38f, h * .22f)
            lineTo(w * .50f, h * .38f); lineTo(w * .98f, h * .38f)
            lineTo(w * .98f, h * .92f); lineTo(w * .02f, h * .92f); close()
        }
        drawPath(path, FolderBlue)
    }
}
@Composable
private fun NodeIcon(n: Node, size: Int = 52) {
    if (n.isDir) {
        Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
            FolderGlyph((size * 1.15f).toInt())
        }
        return
    }
    val bg = when {
        extOf(n) == "pdf" -> Color(0xFFF6D7D7)
        extOf(n) in setOf("ppt","pptx","key","odp") -> Color(0xFFFBE8C8)
        extOf(n) in setOf("xls","xlsx","csv","ods") -> Color(0xFFD7F0E2)
        isMedia(n) -> Color(0xFFE7E2FA)
        extOf(n) in setOf("zip","rar","7z","tar","gz") -> Color(0xFFE2E8F0)
        else -> IosSearch
    }
    val fg = when {
        extOf(n) == "pdf" -> Color(0xFFC0392B)
        extOf(n) in setOf("xls","xlsx","csv","ods") -> Color(0xFF1E7A4C)
        isMedia(n) -> Lilac
        else -> Blue
    }
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(bg),
        contentAlignment = Alignment.Center) {
        SfIcon(kindFor(n), fg, (size * 0.58).toInt())
    }
}
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadUiPrefs(this)
        setContent {
            var dark by remember { mutableStateOf(darkTheme) }
            MaterialTheme(colorScheme = if (dark) darkColorScheme(
                primary = Blue, background = IosBg, surface = CardBg,
                onBackground = Ink, onSurface = Ink,
                surfaceVariant = CardBg, onSurfaceVariant = Muted,
                outline = IosSep) else lightColorScheme(
                primary = Blue, background = IosBg,
                surface = Color.White, onBackground = Ink,
                onSurface = Ink, surfaceVariant = CardBg,
                onSurfaceVariant = Muted, outline = IosSep)) {
                Root(dark) { v ->
                    dark = v; darkTheme = v
                    Store.putBool(this@MainActivity, "dark_theme", v)
                }
            }
        }
    }
}

@Composable
private fun Root(dark: Boolean, setDark: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var catalog by remember { mutableStateOf(Store.loadCatalog(ctx)) }
    var refresh by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var screen by remember { mutableStateOf("files") }
    var activeChat by remember { mutableLongStateOf(Store.getLong(ctx, "active_chat", 0)) }
    var homeQuery by remember { mutableStateOf("") }
    var currentId by remember { mutableStateOf("root") }
    var showTrash by remember { mutableStateOf(false) }
    var crash by remember { mutableStateOf(CrashLog.last(ctx)) }
    var prefsTick by remember { mutableIntStateOf(0) }
    fun prefsChanged() { loadUiPrefs(ctx); prefsTick++; refresh++ }
    val showTabFiles = Store.getBool(ctx, "tab_files", true)
    val showTabRecents = Store.getBool(ctx, "tab_recents", true)
    val showTabStorage = Store.getBool(ctx, "tab_storage", true)
    // Reproductor global: audio primero en mini encima de las
    // pestañas inferiores, al tocar la portada se abre grande;
    // vídeo directamente a pantalla completa.
    var playNode by remember { mutableStateOf<Node?>(null) }
    var playQueue by remember { mutableStateOf<List<Node>>(emptyList()) }
    var playerExpanded by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var playPosition by remember { mutableLongStateOf(0L) }
    var playDuration by remember { mutableLongStateOf(0L) }
    var playError by remember { mutableStateOf("") }
    fun startPlay(node: Node, queue: List<Node>) {
        playQueue = queue.filter { isPlayable(it) &&
            isAudio(it) == isAudio(node) }
            .ifEmpty { listOf(node) }
        playNode = node
        playerExpanded = isVideo(node)
        playError = ""; playPosition = 0L; playDuration = 0L
    }
    fun advancePlay(delta: Int) {
        val cur = playNode ?: return
        val idx = playQueue.indexOfFirst { it.id == cur.id }
        val next = playQueue.getOrNull(idx + delta)
        if (next != null) startPlay(next, playQueue)
        else { player?.pause(); playing = false }
    }
    DisposableEffect(playNode?.id) {
        val node = playNode
        var created: ExoPlayer? = null
        if (node == null) { player = null; playing = false }
        else {
            val p = ExoPlayer.Builder(ctx).build().apply {
                val source = ProgressiveMediaSource.Factory(
                    CloudtelDataSourceFactory(ctx, node))
                    .createMediaSource(
                        MediaItem.fromUri("cloudtel://play/" + node.id))
                setMediaSource(source)
                addListener(object : Player.Listener {
                    override fun onPlayerError(e: PlaybackException) {
                        playError = e.message ?: t("No se pudo reproducir",
                            "Could not play")
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        playing = isPlaying
                    }
                })
                prepare(); playWhenReady = true
            }
            player = p; playing = true; created = p
        }
        onDispose {
            created?.release()
            if (player === created) player = null
        }
    }
    LaunchedEffect(player, playNode?.id) {
        var endedFor = ""
        while (true) {
            val p = player
            if (p != null && playNode != null) {
                playPosition = p.currentPosition.coerceAtLeast(0)
                playDuration = p.duration.takeIf { it > 0 } ?: 0L
                playing = p.isPlaying
                if (p.playbackState == Player.STATE_ENDED &&
                    endedFor != playNode!!.id) {
                    endedFor = playNode!!.id
                    if (isAudio(playNode!!)) advancePlay(1)
                }
            }
            delay(500)
        }
    }

    fun toast(m: String) { Toast.makeText(ctx, m, Toast.LENGTH_LONG).show() }
    fun run(label: String, publish: Boolean = false, block: suspend () -> String) {
        if (busy) return
        busy = true; status = label
        scope.launch {
            try {
                val msg = withContext(Dispatchers.IO) {
                    val r = block()
                    if (publish) Service.publishCatalog(ctx, catalog) { s ->
                        scope.launch { status = s }
                    }
                    r
                }
                status = msg; toast(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                status = "⚠ ${e.message ?: e.javaClass.simpleName}"
                toast(status)
            } finally {
                busy = false; refresh++
            }
        }
    }
    fun sync() = run(t("Sincronizando…", "Syncing…")) {
        val remote = Service.fetchCatalog(ctx) { s -> scope.launch { status = s } }
        if (remote != null) { catalog = remote; t("Catálogo sincronizado", "Catalog synced") }
        else if (!Service.lastCatalogFound && Service.primaryChat(ctx) != 0L &&
            Service.password(ctx).isNotEmpty() && Td.ready) {
            Service.publishCatalog(ctx, catalog)
            t("wdcat.bin y wdcat.json creados en el canal",
                "wdcat.bin and wdcat.json created in the channel")
        } else Service.lastCatalogError.ifEmpty {
            t("Sin catálogo remoto", "No remote catalog") }
    }

    LaunchedEffect(Unit) {
        if (Store.secret(ctx, "api_id").isNotEmpty()) {
            // Al abrir, primero el wdcat: de ahí se reconstruye
            // toda la nube (carpetas, archivos y configuración).
            scope.launch {
                val remote = withContext(Dispatchers.IO) {
                    Td.ensure(ctx, 30_000)
                    if (Td.ready && Service.primaryChat(ctx) != 0L &&
                        Service.password(ctx).isNotEmpty())
                        Service.fetchCatalog(ctx) { st ->
                            scope.launch { status = st } }
                    else null
                }
                if (remote != null) {
                    catalog = remote; refresh++
                    status = t("Nube reconstruida desde el wdcat",
                        "Cloud rebuilt from wdcat")
                }
            }
        }
    }
    if (crash != null) {
        AlertDialog(onDismissRequest = { crash = null },
            title = { Text(t("La app se cerró la última vez", "The app closed last time")) },
            text = {
                Text(crash!!.take(3000), fontSize = 12.sp,
                    modifier = Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                TextButton(onClick = { CrashLog.clear(ctx); crash = null }) {
                    Text(t("Borrar y seguir", "Delete and continue")) }
            },
            dismissButton = {
                TextButton(onClick = { crash = null }) { Text(t("Seguir", "Continue")) }
            })
    }
    fun selectStorage(chatId: Long) {
        activeChat = chatId
        Store.putLong(ctx, "active_chat", chatId)
        if (chatId != 0L) {
            Store.putLong(ctx, "target_chat", chatId)
            Store.putBool(ctx, "rotation", false)
        }
        currentId = "root"; showTrash = false; refresh++
        if (chatId == -1L) screen = "files"
    }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().background(IosBg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(36.dp)
            .background(CardBg).padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (busy) { CircularProgressIndicator(Modifier.size(16.dp), color = Blue)
                Spacer(Modifier.width(8.dp)) }
            Text(status, color = Blue, fontSize = 13.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (busy) TextButton(onClick = { Service.cancelled = true }) {
                Text(t("Cancelar", "Cancel")) }
        }
        Box(Modifier.weight(1f)) {
            when (screen) {
                "settings" -> Column(Modifier.fillMaxSize()
                    .padding(horizontal = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 12.dp)) {
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(50))
                            .background(LilacBg), contentAlignment = Alignment.Center) {
                            SfIcon("storage", Blue, 24) }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(t("Almacenamiento", "Storage"), fontSize = 34.sp, letterSpacing = (-0.5).sp,
                                fontWeight = FontWeight.Bold, color = Ink)
                            Text(t("Cuenta, cifrado y almacenamientos",
                                   "Account, encryption and storages"),
                                color = Muted, fontSize = 14.sp)
                        }
                        Spacer(Modifier.weight(1f))
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(50))
                            .background(IosSearch)
                            .clickable { fossifyOptionsRequest++ },
                            contentAlignment = Alignment.Center) {
                            SfIcon("dots", Ink, 22) }
                    }
                    FossifyOptions(catalog, dark, setDark,
                        { prefsChanged() },
                        { label, publish, block -> run(label, publish, block) },
                        openCloudFolder = { id ->
                            currentId = id; screen = "files" },
                        openLocalFolder = { path ->
                            Store.put(ctx, "local_path", path)
                            selectStorage(-1) },
                        goSettings = {}, sync = { sync() },
                        showFavorites = { screen = "fav" },
                        showTrash = { showTrash = true; screen = "files" })
                    SettingsScreen(catalog, { m -> status = m }, { refresh++ },
                        { sync() }, { catalog = Store.loadCatalog(ctx); refresh++ })
                }
                "home" -> HomeScreen(catalog, activeChat, { selectStorage(it) },
                    homeQuery, { homeQuery = it }, refresh, busy,
                    { label, publish, block -> run(label, publish, block) },
                    { m -> status = m }, { sync() },
                    { screen = "files" }, { id -> currentId = id; screen = "files" },
                    { n, q -> startPlay(n, q) }, dark, setDark,
                    { prefsChanged() }, prefsTick,
                    { screen = "settings" }, { screen = "fav" })
                "fav" -> FilesScreen(catalog, currentId, { currentId = it },
                    showTrash, { showTrash = it }, refresh, busy,
                    { label, publish, block -> run(label, publish, block) },
                    { m -> status = m }, activeChat, { selectStorage(it) },
                    true, homeQuery, { sync() }, { screen = "settings" },
                    { n, q -> startPlay(n, q) }, dark, setDark,
                    { prefsChanged() }, prefsTick)
                else -> FilesScreen(catalog, currentId, { currentId = it },
                    showTrash, { showTrash = it }, refresh, busy,
                    { label, publish, block -> run(label, publish, block) },
                    { m -> status = m }, activeChat, { selectStorage(it) },
                    false, homeQuery, { sync() }, { screen = "settings" },
                    { n, q -> startPlay(n, q) }, dark, setDark,
                    { prefsChanged() }, prefsTick)
            }
        }
        // Mini reproductor de audio encima de las pestañas
        // inferiores: portada pequeña, atrás, pausa, adelante.
        // Al tocar la portada se abre el reproductor grande.
        val miniNode = playNode
        if (miniNode != null && isAudio(miniNode) && !playerExpanded) {
            Row(Modifier.fillMaxWidth()
                .shadow(8.dp).background(CardBg)
                .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp)
                    .clip(RoundedCornerShape(10.dp)).background(LilacBg)
                    .clickable { playerExpanded = true },
                    contentAlignment = Alignment.Center) {
                    NodeThumb(miniNode, Modifier.fillMaxSize(), 34)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)
                    .clickable { playerExpanded = true }) {
                    Text(miniNode.name, color = Ink,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(fmtTime(playPosition) + " / " +
                        fmtTime(playDuration) +
                        if (playError.isNotEmpty()) " · ⚠" else "",
                        color = Muted, fontSize = 12.sp, maxLines = 1)
                }
                PlayerButton("prev", 24) { advancePlay(-1) }
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(50))
                    .background(Blue)
                    .clickable {
                        val pl = player
                        if (pl != null) {
                            if (pl.isPlaying) pl.pause() else pl.play()
                            playing = pl.isPlaying
                        }
                    }, contentAlignment = Alignment.Center) {
                    SfIcon(if (playing) "pause" else "play",
                        Color.White, 26) }
                PlayerButton("next", 24) { advancePlay(1) }
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(50))
                    .clickable { playNode = null; playerExpanded = false },
                    contentAlignment = Alignment.Center) {
                    Text("✕", color = Muted, fontSize = 17.sp) }
            }
        }
        Row(Modifier.fillMaxWidth()
            .background(FossifyBar)
            .navigationBarsPadding().padding(top = 6.dp, bottom = 4.dp)) {
            val tabs = listOf(
                Triple("files", "folder", t("Archivos", "Files")),
                Triple("home", "clock", t("Recientes", "Recent")),
                Triple("settings", "storage", t("Almacenamiento", "Storage")))
                .filter { (id, _, _) -> when (id) {
                    "files" -> showTabFiles
                    "home" -> showTabRecents
                    else -> showTabStorage } }
                .ifEmpty { listOf(Triple("files", "folder",
                    t("Archivos", "Files"))) }
            for ((id, icon, label) in tabs) {
                val selectedTab = screen == id || (id == "files" && screen == "fav")
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .clickable { screen = id; if (id == "files") showTrash = false }
                    .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    SfIcon(icon, if (selectedTab) Blue else Ink, 25)
                    Text(label, fontSize = 11.sp,
                        color = if (selectedTab) Blue else Ink,
                        fontWeight = if (selectedTab) FontWeight.Bold
                                     else FontWeight.Normal)
                }
            }
        }
    }
    val fullNode = playNode
    if (fullNode != null && playerExpanded) {
        FullPlayer(fullNode, player, playing, playPosition,
            playDuration, playError,
            onToggle = {
                val pl = player
                if (pl != null) {
                    if (pl.isPlaying) pl.pause() else pl.play()
                    playing = pl.isPlaying
                }
            },
            onSeekTo = { ms -> player?.seekTo(ms); playPosition = ms },
            onSeekBy = { delta ->
                val pl = player
                if (pl != null) {
                    val target = (pl.currentPosition + delta)
                        .coerceAtLeast(0)
                    pl.seekTo(target); playPosition = target
                }
            },
            onPrev = { advancePlay(-1) },
            onNext = { advancePlay(1) },
            onMinimize = { playerExpanded = false },
            onClose = { playNode = null; playerExpanded = false })
    }
    }
}

@Composable
private fun SyncRoundButton(busy: Boolean, sync: () -> Unit) {
    Box(Modifier.size(46.dp)
        .shadow(5.dp, RoundedCornerShape(50))
        .clip(RoundedCornerShape(50))
        .background(Blue)
        .clickable(enabled = !busy) { sync() },
        contentAlignment = Alignment.Center) {
        if (busy) CircularProgressIndicator(Modifier.size(22.dp),
            color = Color.White, strokeWidth = 2.5.dp)
        else SfIcon("sync", Color.White, 26)
    }
}

@Composable
private fun StorageSelector(catalog: Catalog, activeChat: Long,
                            selectStorage: (Long) -> Unit, refresh: Int) {
    val ctx = LocalContext.current
    val chats = remember(refresh) { Store.chats(ctx) }
    var open by remember { mutableStateOf(false) }
    val primary = Service.primaryChat(ctx)
    val active = chats.find { it.chatId == activeChat }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
        .background(FossifyDialog)
        .clickable { open = true }.padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(if (activeChat == -1L) t("Almacenamiento interno",
                "Internal storage")
             else if (active == null) t("Nube · Todos los almacenamientos",
                "Cloud · All storages")
             else active.displayName +
                if (active.chatId == primary) " · " +
                    t("principal", "primary") else "",
            fontSize = 16.sp, color = Ink, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        SfIcon("chevdown", Muted, 18)
    }
    if (open) {
        AlertDialog(onDismissRequest = { open = false },
            title = { Text(t("Cambiar almacenamiento", "Switch storage")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(t("Elige el canal, grupo o contacto donde ver y " +
                            "guardar tus archivos. El principal guarda " +
                            "wdcat.bin y wdcat.json al sincronizar.",
                           "Choose the channel, group or contact to view " +
                            "and store files. The primary stores " +
                            "wdcat.bin and wdcat.json on sync."),
                        fontSize = 13.sp, color = Muted)
                    MenuItem((if (activeChat == -1L) "✓ " else "") +
                        t("Almacenamiento interno", "Internal storage")) {
                        selectStorage(-1); open = false }
                    MenuItem((if (activeChat == 0L) "✓ " else "") +
                        t("Todos los almacenamientos", "All storages")) {
                        selectStorage(0); open = false }
                    for (ch in chats) {
                        MenuItem((if (activeChat == ch.chatId) "✓ " else "") +
                            ch.displayName + " · " +
                            ch.kind +
                            (if (ch.chatId == primary) " · " +
                                t("principal", "primary") else "")) {
                            selectStorage(ch.chatId); open = false }
                    }
                    if (chats.isEmpty()) Text(t(
                        "Aún no hay almacenamientos: añádelos en Perfil.",
                        "No storages yet: add them in Profile."), color = Muted)
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { open = false }) {
                    Text(t("Cerrar", "Close")) } })
    }
}

@Composable
private fun FossifySearchBar(query: String, setQuery: (String) -> Unit,
    onSort: (() -> Unit)? = null, onStar: (() -> Unit)? = null,
    starActive: Boolean = false, onDots: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(50))
        .background(IosSearch).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SfIcon("search", Ink, 22)
        Spacer(Modifier.width(14.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text(t("Buscar", "Search"),
                color = Muted, fontSize = 17.sp)
            BasicTextField(query, setQuery, singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    color = Ink, fontSize = 17.sp),
                modifier = Modifier.fillMaxWidth())
        }
        if (onSort != null) Box(Modifier.size(40.dp)
            .clip(RoundedCornerShape(50)).clickable { onSort() },
            contentAlignment = Alignment.Center) { SfIcon("sort", Ink, 22) }
        if (onStar != null) Box(Modifier.size(40.dp)
            .clip(RoundedCornerShape(50)).clickable { onStar() },
            contentAlignment = Alignment.Center) {
            SfIcon("star", if (starActive) Blue else Ink, 22) }
        if (onDots != null) Box(Modifier.size(40.dp)
            .clip(RoundedCornerShape(50)).clickable { onDots() },
            contentAlignment = Alignment.Center) { SfIcon("dots", Ink, 22) }
    }
}


// Opciones del menú ⋮ tipo Fossify (Ángel, 2027-01-01):
// ocultos, columnas, tema oscuro, fecha, favoritos, pestañas,
// tirar para refrescar y mantener fecha de modificación.
@Composable
private fun FossifyOptions(
    catalog: Catalog, dark: Boolean, setDark: (Boolean) -> Unit,
    prefsChanged: () -> Unit, run: (String, Boolean, suspend () -> String) -> Unit,
    openCloudFolder: (String) -> Unit, openLocalFolder: (String) -> Unit,
    goSettings: () -> Unit, sync: () -> Unit,
    showFavorites: () -> Unit = {}, showTrash: () -> Unit = {},
    extra: @Composable () -> Unit = {}
) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var sub by remember { mutableStateOf("") }
    // El botón ⋮ lo pinta la barra de búsqueda; aquí solo se
    // expone el diálogo mediante un estado compartido simple:
    // se abre con el evento guardado en preferencias de sesión.
    LaunchedEffect(Unit) { }
    if (open) {
        AlertDialog(onDismissRequest = { open = false },
            containerColor = FossifyDialog, shape = RoundedCornerShape(28.dp),
            title = { Text(t("Opciones", "Options"), color = Ink) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                extra()
                val showHidden = Store.getBool(ctx, "show_hidden", false)
                MenuItem(if (showHidden) t("No mostrar ocultos", "Hide hidden")
                         else t("Mostrar ocultos", "Show hidden")) {
                    Store.putBool(ctx, "show_hidden", !showHidden)
                    open = false; prefsChanged() }
                MenuItem(t("Recuento de columnas", "Column count")) {
                    open = false; sub = "columns" }
                MenuItem(if (dark) t("Tema claro", "Light theme")
                         else t("Tema oscuro", "Dark theme")) {
                    open = false; setDark(!dark); prefsChanged() }
                MenuItem(t("Formato de fecha", "Date format")) {
                    open = false; sub = "date" }
                MenuItem(t("Administrar favoritos", "Manage favorites")) {
                    open = false; sub = "favorites" }
                MenuItem(t("Favoritos", "Favorites")) {
                    open = false; showFavorites() }
                MenuItem(t("Administrar pestañas mostradas", "Manage shown tabs")) {
                    open = false; sub = "tabs" }
                val pull = Store.getBool(ctx, "pull_refresh", true)
                MenuItem((if (pull) "✓ " else "") +
                    t("Tirar desde arriba para refrescar", "Pull down to refresh")) {
                    Store.putBool(ctx, "pull_refresh", !pull)
                    open = false; prefsChanged() }
                val keep = Store.getBool(ctx, "keep_mtime", true)
                MenuItem((if (keep) "✓ " else "") +
                    t("Mantener la última fecha de modificación",
                      "Keep last modified date")) {
                    Store.putBool(ctx, "keep_mtime", !keep)
                    open = false; prefsChanged() }
                MenuItem(t("Papelera", "Trash")) { open = false; showTrash() }
                MenuItem(t("Sincronizar wdcat", "Sync wdcat")) {
                    open = false; sync() }
                MenuItem(t("Almacenamiento y ajustes", "Storage and settings")) {
                    open = false; goSettings() }
            } },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { open = false }) {
                Text(t("Cancelar", "Cancel"), color = Blue) } })
    }
    when (sub) {
        "columns" -> {
            val cur = Store.getInt(ctx, "columns", 0)
            AlertDialog(onDismissRequest = { sub = "" },
                containerColor = FossifyDialog, shape = RoundedCornerShape(28.dp),
                title = { Text(t("Recuento de columnas", "Column count"), color = Blue) },
                text = { LazyColumn(Modifier.heightIn(max = 460.dp)) {
                    item { Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable {
                            Store.putInt(ctx, "columns", 0)
                            Store.putBool(ctx, "grid", true)
                            sub = ""; prefsChanged() }) {
                        Checkbox(cur == 0, { Store.putInt(ctx, "columns", 0)
                            Store.putBool(ctx, "grid", true)
                            sub = ""; prefsChanged() })
                        Text(t("Automático (pellizco)", "Automatic (pinch)"),
                            color = Ink, fontSize = 16.sp) } }
                    items((1..15).toList()) { n ->
                        Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable {
                                Store.putInt(ctx, "columns", n)
                                Store.putBool(ctx, "grid", true)
                                sub = ""; prefsChanged() }) {
                            Checkbox(cur == n, {
                                Store.putInt(ctx, "columns", n)
                                Store.putBool(ctx, "grid", true)
                                sub = ""; prefsChanged() })
                            Text(if (n == 1) t("1 columna", "1 column")
                                 else t("$n columnas", "$n columns"),
                                color = Ink, fontSize = 16.sp)
                        }
                    }
                } },
                confirmButton = {},
                dismissButton = { TextButton(onClick = { sub = "" }) {
                    Text(t("Cancelar", "Cancel"), color = Blue) } })
        }
        "date" -> {
            var tmp by remember { mutableStateOf(Store.get(ctx, "date_format", "dd/MM/yyyy")) }
            var tmp24 by remember { mutableStateOf(Store.getBool(ctx, "use_24h", true)) }
            AlertDialog(onDismissRequest = { sub = "" },
                containerColor = FossifyDialog, shape = RoundedCornerShape(28.dp),
                title = { Text(t("Formato de fecha", "Date format"), color = Blue) },
                text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                    val sample = java.util.Calendar.getInstance().apply {
                        set(2023, 1, 15, 13, 5) }.time
                    for (pat in listOf("dd.MM.yyyy", "dd/MM/yyyy", "MM/dd/yyyy",
                        "dd-MM-yyyy", "MM-dd-yyyy", "yyyy-MM-dd",
                        "dd MMMM yyyy", "MMMM dd yyyy")) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clickable { tmp = pat }) {
                            RadioButton(tmp == pat, { tmp = pat })
                            Text(SimpleDateFormat(pat, Locale.getDefault())
                                .format(sample), color = Ink, fontSize = 16.sp)
                        }
                    }
                    HorizontalDivider(color = IosSep,
                        modifier = Modifier.padding(vertical = 8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clickable { tmp24 = !tmp24 }) {
                        Checkbox(tmp24, { tmp24 = it })
                        Text(t("Usar el formato 24 horas", "Use 24-hour format"),
                            color = Ink, fontSize = 16.sp)
                    }
                } },
                confirmButton = { TextButton(onClick = {
                    Store.put(ctx, "date_format", tmp)
                    Store.putBool(ctx, "use_24h", tmp24)
                    sub = ""; prefsChanged()
                }) { Text(t("De acuerdo", "OK"), color = Blue) } },
                dismissButton = { TextButton(onClick = { sub = "" }) {
                    Text(t("Cancelar", "Cancel"), color = Blue) } })
        }
        "tabs" -> {
            var f by remember { mutableStateOf(Store.getBool(ctx, "tab_files", true)) }
            var r by remember { mutableStateOf(Store.getBool(ctx, "tab_recents", true)) }
            var a by remember { mutableStateOf(Store.getBool(ctx, "tab_storage", true)) }
            AlertDialog(onDismissRequest = { sub = "" },
                containerColor = FossifyDialog, shape = RoundedCornerShape(28.dp),
                title = { Text(t("Administrar pestañas mostradas",
                    "Manage shown tabs"), color = Ink) },
                text = { Column {
                    for ((label, value, set) in listOf(
                        Triple(t("Archivos", "Files"), f, { v: Boolean -> f = v }),
                        Triple(t("Archivos recientes", "Recent files"), r,
                            { v: Boolean -> r = v }),
                        Triple(t("Análisis de almacenamiento", "Storage analysis"), a,
                            { v: Boolean -> a = v }))) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clickable { set(!value) }) {
                            Checkbox(value, { set(it) })
                            Text(label, color = Ink, fontSize = 16.sp)
                        }
                    }
                } },
                confirmButton = { TextButton(onClick = {
                    if (!f && !r && !a) f = true
                    Store.putBool(ctx, "tab_files", f)
                    Store.putBool(ctx, "tab_recents", r)
                    Store.putBool(ctx, "tab_storage", a)
                    sub = ""; prefsChanged()
                }) { Text(t("De acuerdo", "OK"), color = Blue) } },
                dismissButton = { TextButton(onClick = { sub = "" }) {
                    Text(t("Cancelar", "Cancel"), color = Blue) } })
        }
        "favorites" -> {
            var tick by remember { mutableIntStateOf(0) }
            val localFavs = remember(tick) {
                Store.get(ctx, "fav_local_paths").split("\n")
                    .filter { it.isNotEmpty() } }
            AlertDialog(onDismissRequest = { sub = "" },
                containerColor = FossifyDialog, shape = RoundedCornerShape(28.dp),
                title = { Text(t("Administrar favoritos", "Manage favorites"),
                    color = Ink) },
                text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(t("Seleccione una carpeta", "Select a folder"),
                        color = Blue, fontSize = 16.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(t("Nube", "Cloud"), fontWeight = FontWeight.Bold, color = Ink)
                    val folders = catalog.nodes.filter { it.isDir && !it.trashed }
                    if (folders.isEmpty()) Text(t("Sin carpetas en la nube",
                        "No cloud folders"), color = Muted)
                    for (n in folders) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()) {
                            Checkbox(n.favorite, { on ->
                                n.favorite = on; tick++
                                run(t("Guardando…", "Saving…"), true) {
                                    t("Favoritos guardados", "Favorites saved") }
                            })
                            Column(Modifier.weight(1f).clickable {
                                sub = ""; openCloudFolder(n.id) }) {
                                Text(n.name, color = Ink, fontSize = 16.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val count = catalog.nodes.count {
                                    it.parentId == n.id && !it.trashed }
                                Text("$count " + t(if (count == 1) "elemento"
                                    else "elementos",
                                    if (count == 1) "item" else "items"),
                                    color = Muted, fontSize = 13.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(t("Almacenamiento interno", "Internal storage"),
                        fontWeight = FontWeight.Bold, color = Ink)
                    if (localFavs.isEmpty()) Text(t(
                        "Sin carpetas favoritas del dispositivo. En el " +
                        "almacenamiento interno, mantén pulsada una " +
                        "carpeta y toca Favorito.",
                        "No device favorite folders. In internal storage, " +
                        "long-press a folder and tap Favorite."), color = Muted)
                    for (path in localFavs) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()) {
                            Checkbox(true, { on ->
                                if (!on) {
                                    Store.put(ctx, "fav_local_paths",
                                        localFavs.filter { it != path }
                                            .joinToString("\n"))
                                    tick++; prefsChanged()
                                }
                            })
                            Column(Modifier.weight(1f).clickable {
                                sub = ""; openLocalFolder(path) }) {
                                Text(File(path).name.ifEmpty { path }, color = Ink,
                                    fontSize = 16.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Text(path, color = Muted, fontSize = 12.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                } },
                confirmButton = { TextButton(onClick = { sub = "" }) {
                    Text(t("De acuerdo", "OK"), color = Blue) } },
                dismissButton = { TextButton(onClick = { sub = "" }) {
                    Text(t("Cancelar", "Cancel"), color = Blue) } })
        }
    }
    // Apertura desde fuera: la barra de búsqueda guarda la
    // petición en un estado global de sesión.
    if (fossifyOptionsRequest > 0) {
        LaunchedEffect(fossifyOptionsRequest) {
            open = true; fossifyOptionsRequest = 0
        }
    }
}
private var fossifyOptionsRequest by mutableIntStateOf(0)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PullRefresh(enabled: Boolean, busy: Boolean, onRefresh: () -> Unit,
                        content: @Composable () -> Unit) {
    if (!enabled) { content(); return }
    PullToRefreshBox(isRefreshing = busy, onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize()) { content() }
}

@Composable
private fun HomeScreen(
    catalog: Catalog, activeChat: Long, selectStorage: (Long) -> Unit,
    query: String, setQuery: (String) -> Unit, refresh: Int, busy: Boolean,
    run: (String, Boolean, suspend () -> String) -> Unit,
    setStatus: (String) -> Unit, sync: () -> Unit, goFiles: () -> Unit,
    openFolder: (String) -> Unit,
    onPlay: (Node, List<Node>) -> Unit = { _, _ -> },
    dark: Boolean = false, setDark: (Boolean) -> Unit = {},
    prefsChanged: () -> Unit = {}, prefsTick: Int = 0,
    goSettings: () -> Unit = {}, goFav: () -> Unit = {}
) {
    val ctx = LocalContext.current
    var plusMenu by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    val uploadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        run(t("Subiendo…", "Uploading…"), true) {
            var count = 0
            for (uri in uris) {
                var name = "archivo"; var size = 0L
                ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val si = c.getColumnIndex(OpenableColumns.SIZE)
                        if (ni >= 0) name = c.getString(ni) ?: name
                        if (si >= 0) size = c.getLong(si)
                    }
                }
                val node = Service.upload(ctx, uri, name, size,
                    ctx.contentResolver.getType(uri), "root") { s -> setStatus(s) }
                catalog.nodes.add(node); count++
            }
            t("$count archivo(s) subido(s) cifrado(s)",
              "$count file(s) uploaded encrypted")
        }
    }
    val showHidden = Store.getBool(ctx, "show_hidden", false)
    val files = remember(catalog, activeChat, query, refresh, prefsTick) {
        catalog.nodes.filter { !it.trashed && belongsTo(catalog, it, activeChat) &&
            (showHidden || !isHiddenName(it.name)) &&
            (query.isBlank() || it.name.contains(query, true)) }
    }
    val recents = files.sortedByDescending { it.modifiedAt }.take(20)
    Box(Modifier.fillMaxSize()) {
    PullRefresh(Store.getBool(ctx, "pull_refresh", true), busy, sync) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 8.dp)) {
                CloudLogo(52)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    val activeName = remember(activeChat, refresh) {
                        Store.chats(ctx).find { it.chatId == activeChat }
                    }
                    var showChannel by remember { mutableStateOf(false) }
                    Text(if (showChannel)
                            activeName?.displayName ?:
                                t("Todos los almacenamientos", "All storages")
                         else t("Nube", "Cloud"),
                        fontSize = 34.sp, letterSpacing = (-0.5).sp,
                        fontWeight = FontWeight.Bold, color = Ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { showChannel = !showChannel })
                    Text(if (activeName == null)
                            t("Tus archivos, siempre contigo",
                              "Your files, always with you")
                         else activeName.kind.replaceFirstChar { it.uppercase() } +
                            " · " + t("Tus archivos, siempre contigo",
                                      "Your files, always with you"),
                        color = Muted, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
                SyncRoundButton(busy, sync)
            }
        }
        item { FossifySearchBar(query, setQuery,
            onDots = { fossifyOptionsRequest++ }) }
        item { StorageSelector(catalog, activeChat, { id ->
            selectStorage(id); if (id == -1L) goFiles() }, refresh) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t("Archivos recientes", "Recent files"), fontSize = 20.sp,
                    fontWeight = FontWeight.Bold, color = Ink,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = goFiles) {
                    Text(t("Ver todos", "See all") + " ›", color = Blue) }
            }
        }
        if (activeChat == -1L) item {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(LilacBg).clickable { goFiles() }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                SfIcon("folder", Blue, 28)
                Spacer(Modifier.width(12.dp))
                Text(t("Almacenamiento interno del dispositivo: " +
                        "toca para ver tus carpetas y archivos.",
                       "Device internal storage: tap to see your " +
                        "folders and files."), color = Ink,
                    modifier = Modifier.weight(1f))
                SfIcon("chevron", Lilac, 20)
            }
        }
        if (recents.isEmpty() && activeChat != -1L) item {
            Text(t("Todavía no hay archivos aquí. Toca ＋ para subir.",
                   "No files here yet. Tap ＋ to upload."), color = Muted)
        }
        items(recents, key = { it.id }) { n ->
            Row(Modifier.fillMaxWidth()
                .clickable {
                    if (n.isDir) openFolder(n.id)
                    else if (isPlayable(n)) onPlay(n, recents)
                    else goFiles() }
                .padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                NodeThumb(n, Modifier.size(52.dp), 52)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text((if (n.favorite) "★ " else "") + n.name, color = Ink,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(typeLabel(n) + " · " + fmtSize(
                        if (n.isDir) catalog.nodes.filter {
                            !it.isDir && belongsTo(catalog, it, activeChat) &&
                            generateSequence(it) { x ->
                                catalog.nodes.find { p -> p.id == x.parentId } }
                                .any { p -> p.id == n.id } }.sumOf { it.size }
                        else n.size), color = Muted, fontSize = 13.sp)
                    Text(relDate(n.modifiedAt), color = Muted, fontSize = 13.sp)
                }
                SfIcon("dots", Muted, 20)
            }
        }
        item {
            TextButton(onClick = { sync() }, enabled = !busy) {
                Text(t("Sincronizar wdcat cifrado del principal",
                    "Sync primary encrypted wdcat"), color = Blue) }
        }
        item {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(LilacBg).clickable { goFiles() }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                CloudLogo(44)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t("Tu nube, más cerca", "Your cloud, closer"),
                        fontWeight = FontWeight.Bold, color = Ink)
                    Text(t("Guarda, organiza y comparte tus archivos " +
                            "desde cualquier lugar, cifrados en Telegram.",
                           "Store, organize and share your files from " +
                            "anywhere, encrypted on Telegram."),
                        color = Muted, fontSize = 13.sp)
                }
                SfIcon("chevron", Lilac, 20)
            }
            Spacer(Modifier.height(90.dp))
        }
    }
    }
    Box(Modifier.align(Alignment.BottomEnd).padding(20.dp)
        .size(64.dp).shadow(6.dp, RoundedCornerShape(18.dp))
        .clip(RoundedCornerShape(18.dp)).background(Blue)
        .clickable { plusMenu = true }, contentAlignment = Alignment.Center) {
        SfIcon("plus", Color.White, 28) }
    }
    FossifyOptions(catalog, dark, setDark, prefsChanged, run,
        openCloudFolder = { openFolder(it) },
        openLocalFolder = { path ->
            Store.put(ctx, "local_path", path); selectStorage(-1); goFiles() },
        goSettings = goSettings, sync = sync,
        showFavorites = goFav)
    if (plusMenu) {
        AlertDialog(onDismissRequest = { plusMenu = false },
            title = { Text(t("Añadir", "Add")) },
            text = { Column {
                MenuItem("⬆️ " + t("Subir archivos", "Upload files")) {
                    plusMenu = false; uploadLauncher.launch(arrayOf("*/*")) }
                MenuItem("📁 " + t("Nueva carpeta", "New folder")) {
                    plusMenu = false; newFolder = true }
                MenuItem("⟳ " + t("Sincronizar", "Sync")) {
                    plusMenu = false; sync() }
            } },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { plusMenu = false }) {
                Text(t("Cancelar", "Cancel")) } })
    }
    if (newFolder) {
        var name by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { newFolder = false },
            title = { Text(t("Nueva carpeta", "New folder")) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true,
                label = { Text(t("Nombre", "Name")) }) },
            confirmButton = { TextButton(onClick = {
                if (name.isNotBlank()) {
                    val node = Node(UUID.randomUUID().toString(), "root",
                        name.trim(), true)
                    node.sourceChatId = activeChat
                    catalog.nodes.add(node)
                    run(t("Guardando…", "Saving…"), true) {
                        t("Carpeta creada", "Folder created") }
                }
                newFolder = false
            }) { Text(t("Crear", "Create")) } },
            dismissButton = { TextButton(onClick = { newFolder = false }) {
                Text(t("Cancelar", "Cancel")) } })
    }
}

// Almacenamiento interno del dispositivo (Ángel, 2027-01-01):
// seleccionable en el desplegable, como en Fossify.
@Composable
private fun LocalThumb(f: File, modifier: Modifier, iconSize: Int = 52) {
    val bmp = remember(f.absolutePath, f.lastModified()) {
        try {
            val ext = f.extension.lowercase()
            when {
                ext in setOf("jpg","jpeg","png","gif","webp","bmp","heic") -> {
                    val o = android.graphics.BitmapFactory.Options()
                        .apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(f.absolutePath, o)
                    var sample = 1
                    while (o.outWidth / sample > 320 || o.outHeight / sample > 320)
                        sample *= 2
                    android.graphics.BitmapFactory.decodeFile(f.absolutePath,
                        android.graphics.BitmapFactory.Options()
                            .apply { inSampleSize = sample })
                }
                ext in setOf("mp4","mkv","avi","mov","webm","mp3","flac",
                    "ogg","wav","m4a") -> {
                    val r = android.media.MediaMetadataRetriever()
                    try {
                        r.setDataSource(f.absolutePath)
                        r.embeddedPicture?.let {
                            android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size)
                        } ?: r.getFrameAtTime(1_000_000,
                            android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    } finally { r.release() }
                }
                else -> null
            }
        } catch (e: Exception) { null }
    }
    if (bmp != null) Image(bmp.asImageBitmap(), null, modifier
        .clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
    else if (f.isDirectory) Box(modifier, contentAlignment = Alignment.Center) {
        FolderGlyph(iconSize) }
    else Box(modifier.clip(RoundedCornerShape(12.dp)).background(IosSearch),
        contentAlignment = Alignment.Center) {
        SfIcon(when (f.extension.lowercase()) {
            "mp3","flac","ogg","wav","m4a" -> "audio"
            "mp4","mkv","avi","mov","webm" -> "video"
            "pdf" -> "doc"; else -> "doc" }, Blue, (iconSize * 0.58).toInt())
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LocalFilesArea(
    catalog: Catalog, cloudFolderId: String, query: String,
    sort: String, sortAsc: Boolean, sortNumeric: Boolean,
    grid: Boolean, columns: Int, cellSize: Int, pinch: (Float) -> Unit,
    showHidden: Boolean, refresh: Int, busy: Boolean,
    run: (String, Boolean, suspend () -> String) -> Unit,
    setStatus: (String) -> Unit, prefsChanged: () -> Unit
) {
    val ctx = LocalContext.current
    val root = Environment.getExternalStorageDirectory()
    var path by remember {
        mutableStateOf(Store.get(ctx, "local_path").let {
            val f = File(it)
            if (it.isNotEmpty() && f.isDirectory) f else root }) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh) {
        val f = File(Store.get(ctx, "local_path"))
        if (f.isDirectory && f.absolutePath != path.absolutePath) path = f
    }
    var menuFor by remember { mutableStateOf<File?>(null) }
    var renameFor by remember { mutableStateOf<File?>(null) }
    var deleteFor by remember { mutableStateOf<File?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var copyFor by remember { mutableStateOf<File?>(null) }
    var syncLocalFor by remember { mutableStateOf<File?>(null) }
    var pairTick by remember { mutableIntStateOf(0) }
    fun syncPairNow(pair: SyncPair) {
        run(t("Sincronizando carpeta…", "Syncing folder…"), false) {
            FolderSync.syncPair(ctx, catalog, pair) { st -> setStatus(st) }
        }
    }
    val hasAccess = remember(tick, refresh) {
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else root.canRead() }
    fun go(f: File) { path = f; Store.put(ctx, "local_path", f.absolutePath) }
    BackHandler(enabled = path.absolutePath != root.absolutePath) {
        path.parentFile?.let { go(it) } }
    val entries = remember(path, query, sort, sortAsc, sortNumeric,
        showHidden, tick, refresh, hasAccess) {
        if (!hasAccess) emptyList()
        else (path.listFiles()?.toList() ?: emptyList())
            .filter { (showHidden || !isHiddenName(it.name)) &&
                (query.isBlank() || it.name.contains(query, true)) }
            .sortedWith(Comparator { a, b ->
                if (a.isDirectory != b.isDirectory)
                    return@Comparator if (a.isDirectory) -1 else 1
                val c = when (sort) {
                    "size" -> a.length().compareTo(b.length())
                    "date" -> a.lastModified().compareTo(b.lastModified())
                    "ext" -> a.extension.lowercase()
                        .compareTo(b.extension.lowercase())
                    else -> naturalCompare(a.name, b.name, sortNumeric)
                }
                if (sortAsc) c else -c
            })
    }
    fun mimeOf(f: File): String =
        android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
    fun openFile(f: File) {
        try {
            val uri = FileProvider.getUriForFile(ctx,
                ctx.packageName + ".files", f)
            ctx.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeOf(f))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (e: Exception) {
            Toast.makeText(ctx, e.message, Toast.LENGTH_LONG).show() }
    }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { go(root) }) {
                Text(t("Almacenamiento interno", "Internal storage"),
                    color = if (path == root) Ink else Muted) }
            val rel = path.absolutePath.removePrefix(root.absolutePath)
                .trim('/')
            if (rel.isNotEmpty()) Text("› " + rel.replace("/", " › "),
                color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            else Spacer(Modifier.weight(1f))
            // Icono de sincronizar en la propia carpeta vinculada
            // (Ángel, 2027-01-01): bidireccional con Telegram.
            val pairHere = remember(path, pairTick, refresh) {
                FolderSync.pairForLocal(ctx, path.absolutePath) }
            if (pairHere != null) {
                Text("⇄", color = Blue, fontSize = 18.sp)
                Spacer(Modifier.width(6.dp))
                SyncRoundButton(busy) { syncPairNow(pairHere) }
            }
        }
        if (!hasAccess) {
            Column(Modifier.fillMaxSize().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Text(t("cloudtel necesita permiso de acceso a todos " +
                        "los archivos para mostrar el almacenamiento " +
                        "interno, como Fossify File Manager.",
                       "cloudtel needs all-files access to show internal " +
                        "storage, like Fossify File Manager."),
                    color = Muted)
                Spacer(Modifier.height(16.dp))
                Button(onClick = {
                    try {
                        ctx.startActivity(Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + ctx.packageName)))
                    } catch (e: Exception) {
                        ctx.startActivity(Intent(
                            Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                }) { Text(t("Dar permiso", "Grant permission")) }
                TextButton(onClick = { tick++ }) {
                    Text(t("Ya lo di, reintentar", "Granted, retry")) }
            }
        } else if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(t("Carpeta vacía", "Empty folder"), color = Muted) }
        } else PullRefresh(Store.getBool(ctx, "pull_refresh", true),
            false, { tick++ }) {
            if (grid) LazyVerticalGrid(
                if (columns > 0) GridCells.Fixed(columns)
                else GridCells.Adaptive(cellSize.dp),
                Modifier.fillMaxSize().pinchZoom { pinch(it) },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 96.dp)) {
                items(entries, key = { it.absolutePath }) { f ->
                    Column(Modifier.combinedClickable(
                        onClick = { if (f.isDirectory) go(f) else openFile(f) },
                        onLongClick = { menuFor = f })
                        .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        if (f.isDirectory) FolderGlyph(64)
                        else LocalThumb(f,
                            Modifier.fillMaxWidth().aspectRatio(1f), 64)
                        Spacer(Modifier.height(6.dp))
                        Text(f.name, maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 13.sp, color = Ink)
                    }
                }
            } else LazyColumn(Modifier.fillMaxSize().pinchZoom { pinch(it) },
                contentPadding = PaddingValues(bottom = 96.dp)) {
                items(entries, key = { it.absolutePath }) { f ->
                    val thumb = (cellSize * 0.62f).toInt().coerceIn(40, 118)
                    Row(Modifier.fillMaxWidth().combinedClickable(
                        onClick = { if (f.isDirectory) go(f) else openFile(f) },
                        onLongClick = { menuFor = f })
                        .padding(vertical = 10.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        LocalThumb(f, Modifier.size(thumb.dp), thumb)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.name, color = Ink,
                                fontWeight = FontWeight.SemiBold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text(if (f.isDirectory) {
                                    val c = f.listFiles()?.size ?: 0
                                    "$c " + t(if (c == 1) "elemento" else "elementos",
                                        if (c == 1) "item" else "items")
                                } else fmtSize(f.length()) + " · " +
                                    fmtDate(f.lastModified()),
                                fontSize = 14.sp, color = Muted)
                        }
                        TextButton(onClick = { menuFor = f }) {
                            SfIcon("dots", Muted, 20) }
                    }
                }
            }
        }
    }
    Box(Modifier.align(Alignment.BottomEnd).padding(20.dp)
        .size(64.dp).shadow(6.dp, RoundedCornerShape(18.dp))
        .clip(RoundedCornerShape(18.dp)).background(Blue)
        .clickable { newFolder = true }, contentAlignment = Alignment.Center) {
        SfIcon("plus", Color.White, 28) }
    }
    if (newFolder) {
        var name by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { newFolder = false },
            containerColor = FossifyDialog, shape = RoundedCornerShape(28.dp),
            title = { Text(t("Nueva carpeta", "New folder"), color = Ink) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true,
                label = { Text(t("Nombre", "Name")) }) },
            confirmButton = { TextButton(onClick = {
                if (name.isNotBlank()) {
                    File(path, name.trim()).mkdirs(); tick++
                }
                newFolder = false
            }) { Text(t("Crear", "Create"), color = Blue) } },
            dismissButton = { TextButton(onClick = { newFolder = false }) {
                Text(t("Cancelar", "Cancel"), color = Blue) } })
    }
    menuFor?.let { f ->
        val favs = Store.get(ctx, "fav_local_paths").split("\n")
            .filter { it.isNotEmpty() }
        AlertDialog(onDismissRequest = { menuFor = null },
            containerColor = FossifyDialog, shape = RoundedCornerShape(28.dp),
            title = { Text(f.name, color = Ink, maxLines = 2,
                overflow = TextOverflow.Ellipsis) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text((if (f.isDirectory) t("Carpeta", "Folder")
                      else fmtSize(f.length())) + " · " +
                    fmtDate(f.lastModified()), color = Muted, fontSize = 13.sp)
                if (!f.isDirectory) {
                    MenuItem(t("Abrir", "Open")) { menuFor = null; openFile(f) }
                    MenuItem(t("Compartir", "Share")) {
                        menuFor = null
                        val uri = FileProvider.getUriForFile(ctx,
                            ctx.packageName + ".files", f)
                        ctx.startActivity(Intent.createChooser(
                            Intent(Intent.ACTION_SEND).apply {
                                type = mimeOf(f)
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }, f.name))
                    }
                    MenuItem(t("Subir a la nube cifrado",
                        "Upload to cloud encrypted")) {
                        menuFor = null
                        run(t("Subiendo…", "Uploading…"), true) {
                            val node = Service.uploadFile(ctx, f, f.name,
                                mimeOf(f), cloudFolderId) { s -> setStatus(s) }
                            if (Store.getBool(ctx, "keep_mtime", true))
                                node.modifiedAt = f.lastModified()
                            catalog.nodes.add(node)
                            t("Subido a la nube: ${f.name}",
                              "Uploaded to cloud: ${f.name}")
                        }
                    }
                }
                if (f.isDirectory) {
                    MenuItem(t("Copiar a la nube de Telegram",
                        "Copy to Telegram cloud")) {
                        menuFor = null; copyFor = f }
                    val pair = FolderSync.pairForLocal(ctx, f.absolutePath)
                    if (pair == null) MenuItem(
                        t("Sincronizar con carpeta de Telegram…",
                          "Sync with a Telegram folder…")) {
                        menuFor = null; syncLocalFor = f }
                    else {
                        MenuItem("⇄ " + t("Sincronizar ahora con " +
                            FolderSync.cloudPath(catalog, pair.cloudId),
                            "Sync now")) {
                            menuFor = null; syncPairNow(pair) }
                        MenuItem(t("Quitar sincronización",
                            "Remove sync")) {
                            FolderSync.removePair(ctx, pair)
                            menuFor = null; pairTick++; prefsChanged()
                            Toast.makeText(ctx, t("Sincronización quitada",
                                "Sync removed"), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                if (f.isDirectory) MenuItem(
                    if (f.absolutePath in favs)
                        "★ " + t("Quitar favorito", "Unfavorite")
                    else "☆ " + t("Favorito", "Favorite")) {
                    val next = if (f.absolutePath in favs)
                        favs.filter { it != f.absolutePath }
                    else favs + f.absolutePath
                    Store.put(ctx, "fav_local_paths", next.joinToString("\n"))
                    menuFor = null; prefsChanged()
                    Toast.makeText(ctx, t("Favoritos guardados",
                        "Favorites saved"), Toast.LENGTH_SHORT).show()
                }
                MenuItem(t("Renombrar", "Rename")) {
                    menuFor = null; renameFor = f }
                MenuItem(t("Borrar", "Delete")) {
                    menuFor = null; deleteFor = f }
            } },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { menuFor = null }) {
                Text(t("Cerrar", "Close"), color = Blue) } })
    }
    copyFor?.let { f ->
        CloudFolderPickerDialog(catalog,
            t("Copiar «${f.name}» a…", "Copy to…"),
            onDismiss = { copyFor = null }) { destId ->
            copyFor = null
            run(t("Copiando a la nube…", "Copying to cloud…"), false) {
                FolderSync.copyLocalToCloud(ctx, catalog, f, destId) { st ->
                    setStatus(st) }
            }
        }
    }
    syncLocalFor?.let { f ->
        CloudFolderPickerDialog(catalog,
            t("Sincronizar «${f.name}» con…", "Sync with…"),
            onDismiss = { syncLocalFor = null }) { cloudId ->
            syncLocalFor = null
            run(t("Vinculando y sincronizando…", "Linking and syncing…"),
                false) {
                val pair = FolderSync.addPair(ctx, catalog, cloudId,
                    f.absolutePath)
                FolderSync.syncPair(ctx, catalog, pair) { st -> setStatus(st) }
            }
            pairTick++
        }
    }
    renameFor?.let { f ->
        var name by remember(f.absolutePath) { mutableStateOf(f.name) }
        AlertDialog(onDismissRequest = { renameFor = null },
            containerColor = FossifyDialog, shape = RoundedCornerShape(28.dp),
            title = { Text(t("Renombrar", "Rename"), color = Ink) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = {
                if (name.isNotBlank()) {
                    val dest = File(f.parentFile, name.trim())
                    val lm = f.lastModified()
                    if (f.renameTo(dest) &&
                        Store.getBool(ctx, "keep_mtime", true))
                        dest.setLastModified(lm)
                    tick++
                }
                renameFor = null
            }) { Text(t("Guardar", "Save"), color = Blue) } },
            dismissButton = { TextButton(onClick = { renameFor = null }) {
                Text(t("Cancelar", "Cancel"), color = Blue) } })
    }
    deleteFor?.let { f ->
        AlertDialog(onDismissRequest = { deleteFor = null },
            containerColor = FossifyDialog, shape = RoundedCornerShape(28.dp),
            title = { Text(t("Borrar definitivamente", "Delete permanently"),
                color = Ink) },
            text = { Text(t("Se borrará ${f.name} del dispositivo. " +
                    "No se puede deshacer.",
                    "${f.name} will be deleted from the device. " +
                    "This cannot be undone."), color = Ink) },
            confirmButton = { TextButton(onClick = {
                f.deleteRecursively(); tick++; deleteFor = null
            }) { Text(t("Borrar", "Delete"), color = Blue) } },
            dismissButton = { TextButton(onClick = { deleteFor = null }) {
                Text(t("Cancelar", "Cancel"), color = Blue) } })
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FilesScreen(
    catalog: Catalog, currentId: String, setCurrent: (String) -> Unit,
    showTrash: Boolean, setTrash: (Boolean) -> Unit, refresh: Int, busy: Boolean,
    run: (String, Boolean, suspend () -> String) -> Unit, setStatus: (String) -> Unit,
    activeChat: Long = 0, selectStorage: (Long) -> Unit = {},
    onlyFavorites: Boolean = false, initialQuery: String = "",
    sync: () -> Unit = {}, goSettings: () -> Unit = {},
    onPlay: (Node, List<Node>) -> Unit = { _, _ -> },
    dark: Boolean = false, setDark: (Boolean) -> Unit = {},
    prefsChanged: () -> Unit = {}, prefsTick: Int = 0
) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf(initialQuery) }
    var sort by remember { mutableStateOf(Store.get(ctx, "sort", "name")) }
    var sortAsc by remember { mutableStateOf(Store.getBool(ctx, "sort_asc", true)) }
    var sortNumeric by remember { mutableStateOf(Store.getBool(ctx, "sort_numeric", true)) }
    var grid by remember { mutableStateOf(Store.getBool(ctx, "grid", false)) }
    // Tamaño de iconos/miniaturas con pellizco (64..190 dp).
    var cellSize by remember {
        mutableIntStateOf(Store.getInt(ctx, "cell_size", 96)
            .coerceIn(64, 190)) }
    val listThumb = (cellSize * 0.62f).toInt().coerceIn(40, 118)
    fun pinch(zoom: Float) {
        val next = (cellSize * zoom).toInt().coerceIn(64, 190)
        if (next != cellSize) {
            cellSize = next
            Store.putInt(ctx, "cell_size", next)
        }
    }
    var columns by remember { mutableIntStateOf(Store.getInt(ctx, "columns", 0)) }
    var showHidden by remember { mutableStateOf(Store.getBool(ctx, "show_hidden", false)) }
    LaunchedEffect(prefsTick) {
        columns = Store.getInt(ctx, "columns", 0)
        showHidden = Store.getBool(ctx, "show_hidden", false)
        if (columns > 0) grid = true
    }
    fun touch(n: Node) {
        if (!Store.getBool(ctx, "keep_mtime", true))
            n.modifiedAt = System.currentTimeMillis()
    }
    var showSort by remember { mutableStateOf(false) }
    var showView by remember { mutableStateOf(false) }
    var showPlus by remember { mutableStateOf(false) }
    var favOnly by remember { mutableStateOf(onlyFavorites) }
    // Vista y orden por carpeta (Fossify: «Solo para esta carpeta»).
    LaunchedEffect(currentId) {
        val fk = if (currentId == "root") "root" else currentId
        if (Store.get(ctx, "view_set_$fk").isNotEmpty())
            grid = Store.getBool(ctx, "view_$fk", false)
        else grid = Store.getBool(ctx, "grid", false)
        val sk = Store.get(ctx, "sort_$fk")
        if (sk.isNotEmpty()) {
            sort = sk
            sortAsc = Store.getBool(ctx, "sort_asc_$fk", true)
            sortNumeric = Store.getBool(ctx, "sort_numeric_$fk", true)
        } else {
            sort = Store.get(ctx, "sort", "name")
            sortAsc = Store.getBool(ctx, "sort_asc", true)
            sortNumeric = Store.getBool(ctx, "sort_numeric", true)
        }
    }
    var selecting by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    var menuFor by remember { mutableStateOf<Node?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var renameFor by remember { mutableStateOf<Node?>(null) }
    var moveFor by remember { mutableStateOf<List<Node>?>(null) }
    var confirmDelete by remember { mutableStateOf<List<Node>?>(null) }
    var scanFile by remember { mutableStateOf<File?>(null) }
    var syncCloudFor by remember { mutableStateOf<Node?>(null) }
    var pairTick by remember { mutableIntStateOf(0) }
    fun syncPairNow(pair: SyncPair) {
        run(t("Sincronizando carpeta…", "Syncing folder…"), false) {
            FolderSync.syncPair(ctx, catalog, pair) { st -> setStatus(st) }
        }
    }
    val scanLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()) { ok ->
        val f = scanFile
        if (ok && f != null && f.exists() && f.length() > 0) {
            val stamp = SimpleDateFormat("yyyy-MM-dd HH-mm",
                Locale.getDefault()).format(Date())
            run(t("Guardando escaneo cifrado…", "Saving encrypted scan…"), true) {
                val node = Service.uploadFile(ctx, f,
                    t("Escaneo $stamp.jpg", "Scan $stamp.jpg"),
                    "image/jpeg", currentId) { s -> setStatus(s) }
                catalog.nodes.add(node); f.delete()
                t("Documento escaneado y guardado en la nube",
                    "Document scanned and saved to the cloud")
            }
        } else f?.delete()
        scanFile = null
    }

    fun node(id: String) = catalog.nodes.find { it.id == id }
    fun pathOf(id: String): List<Node> {
        val out = mutableListOf<Node>(); var cur = node(id)
        while (cur != null) { out.add(0, cur); cur = node(cur.parentId) }
        return out
    }
    fun descendants(id: String): List<Node> {
        val out = mutableListOf<Node>()
        fun walk(pid: String) {
            for (n in catalog.nodes.filter { it.parentId == pid }) {
                out.add(n); if (n.isDir) walk(n.id)
            }
        }
        walk(id); return out
    }
    fun folderSize(id: String) = descendants(id).filter { !it.isDir }.sumOf { it.size }

    val uploadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        run(t("Subiendo…", "Uploading…"), true) {
            var count = 0
            for (uri in uris) {
                var name = "archivo"; var size = 0L
                ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val si = c.getColumnIndex(OpenableColumns.SIZE)
                        if (ni >= 0) name = c.getString(ni) ?: name
                        if (si >= 0) size = c.getLong(si)
                    }
                }
                val mime = ctx.contentResolver.getType(uri)
                val node = Service.upload(ctx, uri, name, size, mime, currentId) { s ->
                    setStatus(s)
                }
                if (Store.getBool(ctx, "keep_mtime", true)) {
                    ctx.contentResolver.query(uri,
                        arrayOf("last_modified"), null, null, null)?.use { c ->
                        if (c.moveToFirst() && !c.isNull(0)) {
                            val lm = c.getLong(0)
                            if (lm > 0) node.modifiedAt = lm
                        }
                    }
                }
                catalog.nodes.add(node); count++
            }
            t("$count archivo(s) subido(s) cifrado(s)", "$count file(s) uploaded encrypted")
        }
    }

    BackHandler(enabled = activeChat != -1L &&
        (currentId != "root" || selecting || showTrash)) {
        when {
            selecting -> { selecting = false; selected.clear() }
            showTrash -> setTrash(false)
            else -> setCurrent(node(currentId)?.parentId ?: "root")
        }
    }

    val children = remember(catalog, currentId, query, sort, sortAsc,
        sortNumeric, showTrash, refresh, activeChat, favOnly, showHidden) {
        var list = if (showTrash) catalog.nodes.filter { it.trashed }
            else if (favOnly) catalog.nodes.filter {
                !it.trashed && it.favorite }
            else if (query.isNotBlank()) catalog.nodes.filter {
                !it.trashed && it.name.contains(query, ignoreCase = true) }
            else catalog.nodes.filter { it.parentId == currentId && !it.trashed }
        if (!showHidden) list = list.filter { !isHiddenName(it.name) }
        if (activeChat != 0L && activeChat != -1L) list = list.filter {
            belongsTo(catalog, it, activeChat) }
        val cmp = Comparator<Node> { a, b ->
            if (a.isDir != b.isDir) return@Comparator if (a.isDir) -1 else 1
            val c = when (sort) {
                "size" -> (if (a.isDir) folderSize(a.id) else a.size)
                    .compareTo(if (b.isDir) folderSize(b.id) else b.size)
                "date" -> a.modifiedAt.compareTo(b.modifiedAt)
                "ext" -> {
                    val e = extOf(a).compareTo(extOf(b))
                    if (e != 0) e else naturalCompare(a.name, b.name, sortNumeric)
                }
                else -> naturalCompare(a.name, b.name, sortNumeric)
            }
            if (sortAsc) c else -c
        }
        list.sortedWith(cmp)
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(10.dp))
        FossifySearchBar(query.trimStart(), { query = it },
            onSort = { showSort = true },
            onStar = { favOnly = !favOnly }, starActive = favOnly,
            onDots = { fossifyOptionsRequest++ })
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                StorageSelector(catalog, activeChat, selectStorage, refresh)
            }
            Spacer(Modifier.width(8.dp))
            SyncRoundButton(busy, sync)
        }
        // Icono de sincronizar en la propia carpeta vinculada
        // (Ángel, 2027-01-01): bidireccional con el móvil.
        val pairHere = remember(currentId, pairTick, refresh) {
            if (activeChat == -1L) null
            else FolderSync.pairForCloud(ctx, currentId) }
        if (pairHere != null) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("⇄ " + pairHere.localPath, color = Muted,
                    fontSize = 13.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                SyncRoundButton(busy) { syncPairNow(pairHere) }
            }
        }
        if (showTrash || favOnly || currentId != "root") {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    setTrash(false); favOnly = false; setCurrent("root") }) {
                    Text(t("Nube", "Cloud"), color = Muted) }
                if (showTrash) Text("› " + t("Papelera", "Trash"), color = Ink)
                else if (favOnly) Text("› " + t("Favoritos", "Favorites"), color = Ink)
                else for (n in pathOf(currentId)) {
                    Text("›", color = Muted)
                    TextButton(onClick = { setCurrent(n.id) }) {
                        Text(n.name, color = Ink) }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        if (selecting) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${selected.size} " + t("seleccionado(s)", "selected"),
                color = Ink, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                moveFor = catalog.nodes.filter { it.id in selected }
            }) { Text(t("Mover", "Move")) }
            TextButton(onClick = {
                confirmDelete = catalog.nodes.filter { it.id in selected }
            }) { Text(t("Borrar", "Delete")) }
            TextButton(onClick = { selecting = false; selected.clear() }) {
                Text(t("Salir", "Exit")) }
        }
        Spacer(Modifier.height(6.dp))
        if (activeChat == -1L && !showTrash && !favOnly) {
            LocalFilesArea(catalog, currentId, query, sort, sortAsc,
                sortNumeric, grid, columns, cellSize, { pinch(it) },
                showHidden, refresh, busy, run, setStatus, prefsChanged)
        } else if (children.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (showTrash) t("Papelera vacía", "Trash is empty")
                     else t("Carpeta vacía. Sube un archivo o crea una carpeta.",
                            "Empty folder. Upload a file or create a folder."),
                    color = Muted)
            }
        } else if (grid) {
            PullRefresh(Store.getBool(ctx, "pull_refresh", true), busy, sync) {
            LazyVerticalGrid(if (columns > 0) GridCells.Fixed(columns)
                else GridCells.Adaptive(cellSize.dp),
                Modifier.fillMaxSize().pinchZoom { pinch(it) },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 96.dp)) {
                items(children, key = { it.id }) { n ->
                    Box(Modifier.combinedClickable(
                        onClick = {
                            if (selecting) {
                                if (n.id in selected) selected.remove(n.id) else selected.add(n.id)
                            } else if (n.isDir && !showTrash) setCurrent(n.id)
                            else if (isPlayable(n) && !showTrash) onPlay(n, children)
                            else menuFor = n
                        },
                        onLongClick = {
                            selecting = true
                            if (n.id !in selected) selected.add(n.id)
                        })) {
                        Column(Modifier.padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            if (n.isDir) NodeIcon(n, 64)
                            else NodeThumb(n,
                                Modifier.fillMaxWidth().aspectRatio(1f), 64)
                            Spacer(Modifier.height(6.dp))
                            Text((if (n.id in selected) "☑ " else "") + n.name,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                fontSize = 13.sp, color = Ink)
                        }
                    }
                }
            }
            }
        } else {
            PullRefresh(Store.getBool(ctx, "pull_refresh", true), busy, sync) {
            LazyColumn(Modifier.fillMaxSize().pinchZoom { pinch(it) },
                contentPadding = PaddingValues(bottom = 96.dp)) {
                items(children, key = { it.id }) { n ->
                    Row(Modifier.fillMaxWidth()
                        .combinedClickable(
                            onClick = {
                                if (selecting) {
                                    if (n.id in selected) selected.remove(n.id)
                                    else selected.add(n.id)
                                } else if (n.isDir && !showTrash) setCurrent(n.id)
                                else if (isPlayable(n) && !showTrash) onPlay(n, children)
                                else menuFor = n
                            },
                            onLongClick = {
                                selecting = true
                                if (n.id !in selected) selected.add(n.id)
                            })
                        .padding(vertical = 10.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        NodeThumb(n, Modifier.size(listThumb.dp), listThumb)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text((if (n.id in selected) "☑ " else "") +
                                (if (n.favorite) "★ " else "") + n.name,
                                color = Ink, fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            val count = catalog.nodes.count {
                                it.parentId == n.id && !it.trashed }
                            Text(if (n.isDir) "$count " + t(
                                    if (count == 1) "elemento" else "elementos",
                                    if (count == 1) "item" else "items")
                                  else fmtSize(n.size) + " · " +
                                    relDate(n.modifiedAt),
                                fontSize = 14.sp, color = Muted)
                        }
                        TextButton(onClick = { menuFor = n }) { SfIcon("dots", Muted, 20) }
                    }

                }
            }
            }
        }
    }
    if (activeChat != -1L) Box(Modifier.align(Alignment.BottomEnd).padding(20.dp)
        .size(64.dp).shadow(6.dp, RoundedCornerShape(18.dp))
        .clip(RoundedCornerShape(18.dp)).background(Blue)
        .clickable { showPlus = true }, contentAlignment = Alignment.Center) {
        SfIcon("plus", Color.White, 28) }
    }

    if (showPlus) {
        AlertDialog(onDismissRequest = { showPlus = false },
            containerColor = FossifyDialog, shape = RoundedCornerShape(28.dp),
            title = { Text(t("Añadir", "Add")) },
            text = { Column {
                MenuItem(t("Subir archivos", "Upload files")) {
                    showPlus = false; uploadLauncher.launch(arrayOf("*/*")) }
                MenuItem(t("Escanear documento", "Scan document")) {
                    showPlus = false
                    val dir = File(ctx.cacheDir, "scan").apply { mkdirs() }
                    val f = File(dir, "escaneo-" + System.currentTimeMillis() + ".jpg")
                    scanFile = f
                    scanLauncher.launch(FileProvider.getUriForFile(ctx,
                        ctx.packageName + ".files", f)) }
                MenuItem(t("Nueva carpeta", "New folder")) {
                    showPlus = false; newFolder = true }
                MenuItem(t("Sincronizar", "Sync")) {
                    showPlus = false; sync() }
            } },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showPlus = false }) {
                Text(t("Cancelar", "Cancel")) } })
    }
    FossifyOptions(catalog, dark, setDark, prefsChanged, run,
        openCloudFolder = { id ->
            setTrash(false); favOnly = false; setCurrent(id)
            if (activeChat == -1L) selectStorage(0) },
        openLocalFolder = { path ->
            Store.put(ctx, "local_path", path); selectStorage(-1) },
        goSettings = goSettings, sync = sync,
        showFavorites = { favOnly = true; setTrash(false) },
        showTrash = { setTrash(true) }) {
        MenuItem(t("Vista: cuadrícula / lista", "View: grid / list")) {
            showView = true }
        MenuItem(t("Ordenar por…", "Sort by…")) { showSort = true }
    }
    if (showView) {
        var tmpGrid by remember { mutableStateOf(grid) }
        var onlyFolder by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { showView = false },
            containerColor = FossifyDialog, shape = RoundedCornerShape(28.dp),
            text = { Column {
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clickable { tmpGrid = true }) {
                    RadioButton(tmpGrid, { tmpGrid = true })
                    Text(t("Cuadrícula", "Grid"), fontSize = 17.sp, color = Ink) }
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clickable { tmpGrid = false }) {
                    RadioButton(!tmpGrid, { tmpGrid = false })
                    Text(t("Lista", "List"), fontSize = 17.sp, color = Ink) }
                HorizontalDivider(color = IosSep,
                    modifier = Modifier.padding(vertical = 10.dp))
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clickable { onlyFolder = !onlyFolder }) {
                    Checkbox(onlyFolder, { onlyFolder = it })
                    Text(t("Solo para esta carpeta", "Only for this folder"),
                        fontSize = 16.sp, color = Ink) }
            } },
            confirmButton = { TextButton(onClick = {
                grid = tmpGrid
                val fk = if (currentId == "root") "root" else currentId
                if (onlyFolder) {
                    Store.put(ctx, "view_set_$fk", "1")
                    Store.putBool(ctx, "view_$fk", tmpGrid)
                } else Store.putBool(ctx, "grid", tmpGrid)
                showView = false
            }) { Text(t("De acuerdo", "OK"), color = Blue) } },
            dismissButton = { TextButton(onClick = { showView = false }) {
                Text(t("Cancelar", "Cancel"), color = Blue) } })
    }
    if (showSort) {
        var tmpSort by remember { mutableStateOf(sort) }
        var tmpAsc by remember { mutableStateOf(sortAsc) }
        var tmpNumeric by remember { mutableStateOf(sortNumeric) }
        var onlyFolder by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { showSort = false },
            containerColor = FossifyDialog, shape = RoundedCornerShape(28.dp),
            title = { Text(t("Ordenar por", "Sort by"), color = Blue) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((key, label) in listOf(
                    "name" to t("Nombre", "Name"),
                    "size" to t("Tamaño", "Size"),
                    "date" to t("Modificación", "Modified"),
                    "ext" to t("Extensión", "Extension"))) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clickable { tmpSort = key }) {
                        RadioButton(tmpSort == key, { tmpSort = key })
                        Text(label, fontSize = 16.sp, color = Ink) }
                }
                HorizontalDivider(color = IosSep,
                    modifier = Modifier.padding(vertical = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clickable { tmpAsc = true }) {
                    RadioButton(tmpAsc, { tmpAsc = true })
                    Text(t("Ascendente", "Ascending"), fontSize = 16.sp, color = Ink) }
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clickable { tmpAsc = false }) {
                    RadioButton(!tmpAsc, { tmpAsc = false })
                    Text(t("Descendente", "Descending"), fontSize = 16.sp, color = Ink) }
                HorizontalDivider(color = IosSep,
                    modifier = Modifier.padding(vertical = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clickable { tmpNumeric = !tmpNumeric }) {
                    Checkbox(tmpNumeric, { tmpNumeric = it })
                    Text(t("Ordenar partes numéricas por su valor",
                        "Sort numeric parts by value"),
                        fontSize = 15.sp, color = Ink) }
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clickable { onlyFolder = !onlyFolder }) {
                    Checkbox(onlyFolder, { onlyFolder = it })
                    Text(t("Solo para esta carpeta", "Only for this folder"),
                        fontSize = 15.sp, color = Ink) }
            } },
            confirmButton = { TextButton(onClick = {
                sort = tmpSort; sortAsc = tmpAsc; sortNumeric = tmpNumeric
                val fk = if (currentId == "root") "root" else currentId
                if (onlyFolder) {
                    Store.put(ctx, "sort_$fk", tmpSort)
                    Store.putBool(ctx, "sort_asc_$fk", tmpAsc)
                    Store.putBool(ctx, "sort_numeric_$fk", tmpNumeric)
                } else {
                    Store.put(ctx, "sort", tmpSort)
                    Store.putBool(ctx, "sort_asc", tmpAsc)
                    Store.putBool(ctx, "sort_numeric", tmpNumeric)
                }
                showSort = false
            }) { Text(t("De acuerdo", "OK"), color = Blue) } },
            dismissButton = { TextButton(onClick = { showSort = false }) {
                Text(t("Cancelar", "Cancel"), color = Blue) } })
    }
    if (newFolder) {
        var name by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { newFolder = false },
            title = { Text(t("Nueva carpeta", "New folder")) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true,
                label = { Text(t("Nombre", "Name")) }) },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) {
                        val node = Node(UUID.randomUUID().toString(),
                            currentId, name.trim(), true)
                        node.sourceChatId = activeChat
                        catalog.nodes.add(node)
                        run(t("Guardando…", "Saving…"), true) {
                            t("Carpeta creada", "Folder created") }
                    }
                    newFolder = false
                }) { Text(t("Crear", "Create")) }
            },
            dismissButton = {
                TextButton(onClick = { newFolder = false }) {
                    Text(t("Cancelar", "Cancel")) } })
    }
    renameFor?.let { n ->
        var name by remember(n.id) { mutableStateOf(n.name) }
        AlertDialog(onDismissRequest = { renameFor = null },
            title = { Text(t("Renombrar", "Rename")) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) {
                        n.name = name.trim(); touch(n)
                        run(t("Guardando…", "Saving…"), true) {
                            t("Renombrado", "Renamed") }
                    }
                    renameFor = null
                }) { Text(t("Guardar", "Save")) }
            },
            dismissButton = {
                TextButton(onClick = { renameFor = null }) {
                    Text(t("Cancelar", "Cancel")) } })
    }
    moveFor?.let { moving ->
        val movingIds = moving.map { it.id }.toSet()
        val dests = catalog.nodes.filter {
            it.isDir && !it.trashed && it.id !in movingIds &&
                moving.none { m -> descendants(m.id).any { d -> d.id == it.id } }
        }
        AlertDialog(onDismissRequest = { moveFor = null },
            title = { Text(t("Mover a…", "Move to…")) },
            text = {
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    item {
                        TextButton(onClick = {
                            moving.forEach { it.parentId = "root"; touch(it) }
                            moveFor = null; selecting = false; selected.clear()
                            run(t("Guardando…", "Saving…"), true) {
                                t("Movido a Mi nube", "Moved to My cloud") }
                        }) { Text(t("Mi nube", "My cloud")) }
                    }
                    items(dests, key = { it.id }) { d ->
                        TextButton(onClick = {
                            moving.forEach { it.parentId = d.id; touch(it) }
                            moveFor = null; selecting = false; selected.clear()
                            run(t("Guardando…", "Saving…"), true) {
                                t("Movido a ${d.name}", "Moved to ${d.name}") }
                        }) { Text(pathOf(d.id).joinToString(" / ") { it.name }) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { moveFor = null }) {
                    Text(t("Cancelar", "Cancel")) } })
    }
    confirmDelete?.let { deleting ->
        AlertDialog(onDismissRequest = { confirmDelete = null },
            title = { Text(t("Borrar definitivamente", "Delete permanently")) },
            text = { Text(t(
                "Se borrarán ${deleting.size} elemento(s) y sus trozos cifrados de Telegram. No se puede deshacer.",
                "${deleting.size} item(s) and their encrypted Telegram chunks will be deleted. This cannot be undone.")) },
            confirmButton = {
                TextButton(onClick = {
                    val all = deleting.flatMap { listOf(it) + descendants(it.id) }
                    confirmDelete = null; selecting = false; selected.clear()
                    run(t("Borrando…", "Deleting…"), true) {
                        all.filter { !it.isDir }.forEach { Service.deleteParts(it) }
                        catalog.nodes.removeAll(all.toSet())
                        t("Borrado", "Deleted")
                    }
                }) { Text(t("Borrar", "Delete")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) {
                    Text(t("Cancelar", "Cancel")) } })
    }
    menuFor?.let { n ->
        AlertDialog(onDismissRequest = { menuFor = null },
            title = { Text(n.name, maxLines = 2,
                overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text((if (n.isDir) fmtSize(folderSize(n.id)) else fmtSize(n.size)) +
                        " · " + fmtDate(n.modifiedAt), color = Muted, fontSize = 13.sp)
                    if (!n.isDir && !n.trashed) {
                        if (isPlayable(n)) MenuItem("▶️ " +
                            t("Reproducir", "Play")) {
                            menuFor = null; onPlay(n, children) }
                        MenuItem("⬇️ " + t("Descargar a Descargas", "Download to Downloads")) {
                            menuFor = null
                            run(t("Descargando…", "Downloading…"), false) {
                                val dir = Environment.getExternalStoragePublicDirectory(
                                    Environment.DIRECTORY_DOWNLOADS)
                                val out = File(dir, n.name)
                                Service.download(ctx, n, out) { s -> setStatus(s) }
                                if (Store.getBool(ctx, "keep_mtime", true) &&
                                    n.modifiedAt > 0)
                                    out.setLastModified(n.modifiedAt)
                                t("Guardado en Descargas/${n.name}",
                                    "Saved to Downloads/${n.name}")
                            }
                        }
                        MenuItem("📂 " + t("Abrir", "Open")) {
                            menuFor = null
                            run(t("Descargando…", "Downloading…"), false) {
                                val out = File(File(ctx.cacheDir, "open").apply { mkdirs() }, n.name)
                                Service.download(ctx, n, out) { s -> setStatus(s) }
                                val uri = FileProvider.getUriForFile(ctx,
                                    ctx.packageName + ".files", out)
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, n.mimeType ?: "*/*")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                withContextMain { ctx.startActivity(intent) }
                                t("Abriendo ${n.name}", "Opening ${n.name}")
                            }
                        }
                        MenuItem("↗️ " + t("Compartir", "Share")) {
                            menuFor = null
                            run(t("Descargando…", "Downloading…"), false) {
                                val out = File(File(ctx.cacheDir, "open").apply { mkdirs() }, n.name)
                                Service.download(ctx, n, out) { s -> setStatus(s) }
                                val uri = FileProvider.getUriForFile(ctx,
                                    ctx.packageName + ".files", out)
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = n.mimeType ?: "*/*"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                withContextMain {
                                    ctx.startActivity(Intent.createChooser(intent, n.name)) }
                                t("Compartiendo ${n.name}", "Sharing ${n.name}")
                            }
                        }
                    }
                    if (!n.trashed && n.isDir) {
                        val pair = FolderSync.pairForCloud(ctx, n.id)
                        if (pair == null) MenuItem(
                            "⇄ " + t("Sincronizar con carpeta del móvil…",
                                "Sync with a phone folder…")) {
                            menuFor = null; syncCloudFor = n }
                        else {
                            MenuItem("⇄ " + t("Sincronizar ahora con " +
                                pair.localPath, "Sync now")) {
                                menuFor = null; syncPairNow(pair) }
                            MenuItem(t("Quitar sincronización",
                                "Remove sync")) {
                                FolderSync.removePair(ctx, pair)
                                menuFor = null; pairTick++
                                Toast.makeText(ctx,
                                    t("Sincronización quitada", "Sync removed"),
                                    Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    if (!n.trashed) {
                        MenuItem("✏️ " + t("Renombrar", "Rename")) {
                            menuFor = null; renameFor = n }
                        MenuItem("📦 " + t("Mover a…", "Move to…")) {
                            menuFor = null; moveFor = listOf(n) }
                        MenuItem(if (n.favorite) "★ " + t("Quitar favorito", "Unfavorite")
                                 else "☆ " + t("Favorito", "Favorite")) {
                            n.favorite = !n.favorite; touch(n); menuFor = null
                            run(t("Guardando…", "Saving…"), true) {
                                t("Guardado", "Saved") }
                        }
                        MenuItem("🗑️ " + t("Mover a la papelera", "Move to trash")) {
                            (listOf(n) + descendants(n.id)).forEach { it.trashed = true; touch(it) }
                            menuFor = null
                            run(t("Guardando…", "Saving…"), true) {
                                t("En la papelera", "In trash") }
                        }
                    } else {
                        MenuItem("♻️ " + t("Restaurar", "Restore")) {
                            (listOf(n) + descendants(n.id)).forEach { it.trashed = false; touch(it) }
                            menuFor = null
                            run(t("Guardando…", "Saving…"), true) {
                                t("Restaurado", "Restored") }
                        }
                        MenuItem("❌ " + t("Borrar definitivamente", "Delete permanently")) {
                            menuFor = null; confirmDelete = listOf(n) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { menuFor = null }) {
                    Text(t("Cerrar", "Close")) } })
    }
    syncCloudFor?.let { n ->
        LocalFolderPickerDialog(
            t("Sincronizar «${n.name}» con…", "Sync with…"),
            onDismiss = { syncCloudFor = null }) { localDir ->
            syncCloudFor = null
            run(t("Vinculando y sincronizando…", "Linking and syncing…"),
                false) {
                val pair = FolderSync.addPair(ctx, catalog, n.id,
                    localDir.absolutePath)
                FolderSync.syncPair(ctx, catalog, pair) { st -> setStatus(st) }
            }
            pairTick++
        }
    }
}

@Composable
private fun MenuItem(label: String, onClick: () -> Unit) {
    val clean = label.trimStart { !it.isLetterOrDigit() && it != '✓' && it != '★' && it != '☆' }
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(clean, modifier = Modifier.weight(1f), color = Ink)
        SfIcon("chevron", Muted, 16) }
}

private fun Modifier.horizontalScrollSafe(): Modifier = this

private suspend fun withContextMain(block: () -> Unit) {
    withContext(Dispatchers.Main) { block() }
}

@Composable
private fun SettingsScreen(catalog: Catalog, setStatus: (String) -> Unit,
                           changed: () -> Unit, sync: () -> Unit,
                           onImported: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var apiId by remember { mutableStateOf(Store.secret(ctx, "api_id")) }
    var apiHash by remember { mutableStateOf(Store.secret(ctx, "api_hash")) }
    var phone by remember { mutableStateOf(Store.secret(ctx, "phone")) }
    var code by remember { mutableStateOf("") }
    var tgPass by remember { mutableStateOf("") }
    var encPass by remember { mutableStateOf(Store.secret(ctx, "encryption_password")) }
    var encPass2 by remember { mutableStateOf(Store.secret(ctx, "encryption_password_2")) }
    var chunk by remember { mutableStateOf(Service.chunkMb(ctx).toString()) }
    var rotation by remember { mutableStateOf(Store.getBool(ctx, "rotation", false)) }
    var chats by remember { mutableStateOf<List<TgChat>>(Store.chats(ctx)) }
    var available by remember { mutableStateOf<List<TgChat>>(emptyList()) }
    var chatFilter by remember { mutableStateOf("") }
    var chatSel by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var chatAll by remember { mutableStateOf(false) }
    var authTick by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    var exportPass by remember { mutableStateOf("") }
    var exportSel by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var importUri by remember { mutableStateOf<Uri?>(null) }
    var importPass by remember { mutableStateOf("") }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri -> importUri = uri }

    fun reloadFromStore() {
        apiId = Store.secret(ctx, "api_id")
        apiHash = Store.secret(ctx, "api_hash")
        phone = Store.secret(ctx, "phone")
        encPass = Store.secret(ctx, "encryption_password")
        encPass2 = Store.secret(ctx, "encryption_password_2")
        chunk = Service.chunkMb(ctx).toString()
        rotation = Store.getBool(ctx, "rotation", false)
        chats = Store.chats(ctx)
    }
    fun bg(label: String, block: () -> String) {
        if (busy) return; busy = true; setStatus(label)
        scope.launch {
            try {
                val msg = withContext(Dispatchers.IO) { block() }
                setStatus(msg); Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Ni un OOM ni un error raro dejan «Importando»
                // fijo: se avisa y los campos se relean de Store
                // por si la importación aplicó antes de fallar.
                val m = "⚠ ${e.message ?: e.javaClass.simpleName}"
                setStatus(m); Toast.makeText(ctx, m, Toast.LENGTH_LONG).show()
            } finally {
                busy = false; authTick++; reloadFromStore(); changed()
            }
        }
    }
    fun saveSettings() {
        // Si cambia una contraseña, se guarda la anterior para
        // que Sincronizar todo pueda descifrar y reescribir
        // todo el contenido con las nuevas contraseñas.
        val oldPass = Store.secret(ctx, "encryption_password")
        val oldPass2 = Store.secret(ctx, "encryption_password_2")
        if (oldPass.isNotEmpty() && oldPass != encPass)
            Store.putSecret(ctx, "encryption_password_prev", oldPass)
        if (oldPass2.isNotEmpty() && oldPass2 != encPass2)
            Store.putSecret(ctx, "encryption_password_2_prev", oldPass2)
        Store.putSecret(ctx, "api_id", apiId.trim())
        Store.putSecret(ctx, "api_hash", apiHash.trim())
        Store.putSecret(ctx, "phone", phone.trim())
        Store.putSecret(ctx, "encryption_password", encPass)
        Store.putSecret(ctx, "encryption_password_2", encPass2)
        Store.putInt(ctx, "chunk_mb", chunk.toIntOrNull()?.coerceIn(1, 1900) ?: 75)
        Store.putBool(ctx, "rotation", rotation)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(t("Telegram", "Telegram"), fontSize = 20.sp, fontWeight = FontWeight.Bold,
            color = Ink)
        Text(t("Estado: ", "State: ") + Td.authState +
            if (Td.lastError.isNotEmpty()) " · ${Td.lastError}" else "",
            color = Muted, fontSize = 13.sp)
        OutlinedTextField(apiId, { apiId = it }, label = { Text("api_id") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        PasswordField(apiHash, { apiHash = it }, "api_hash")
        OutlinedTextField(phone, { phone = it },
            label = { Text(t("Teléfono (+34…)", "Phone (+34…)")) },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Row {
            Button(onClick = {
                saveSettings()
                bg(t("Conectando…", "Connecting…")) {
                    Td.ensure(ctx, 5_000)
                    if (Td.authState == "waitPhone") Td.submitPhone(phone)
                    t("Estado: ", "State: ") + Td.authState
                }
            }, enabled = !busy) { Text(t("Conectar", "Connect")) }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = {
                bg(t("Cerrando sesión…", "Logging out…")) {
                    Td.logout(); t("Sesión cerrada", "Logged out") }
            }, enabled = !busy) { Text(t("Cerrar sesión", "Log out")) }
        }
        OutlinedTextField(code, { code = it },
            label = { Text(t("Código de Telegram", "Telegram code")) },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = {
            bg(t("Comprobando código…", "Checking code…")) {
                Td.submitCode(code); Thread.sleep(1500)
                t("Estado: ", "State: ") + Td.authState }
        }, enabled = !busy) { Text(t("Enviar código", "Send code")) }
        PasswordField(tgPass, { tgPass = it },
            t("Contraseña Telegram (2FA, si la pide)",
                "Telegram password (2FA, if asked)"))
        Button(onClick = {
            bg(t("Comprobando…", "Checking…")) {
                Td.submitPassword(tgPass); Thread.sleep(1500)
                t("Estado: ", "State: ") + Td.authState }
        }, enabled = !busy) { Text(t("Enviar contraseña", "Send password")) }

        Spacer(Modifier.height(18.dp))
        Text(t("Cifrado y troceado", "Encryption and chunking"), fontSize = 20.sp,
            fontWeight = FontWeight.Bold, color = Ink)
        PasswordField(encPass, { encPass = it },
            t("Contraseña de cifrado (todos los archivos .bin)",
                "Encryption password (all .bin files)"))
        PasswordField(encPass2, { encPass2 = it },
            t("Segunda contraseña (opcional, doble cifrado)",
                "Second password (optional, double encryption)"))
        Text(t("Si pones las dos, archivos nuevos y wdcat se cifran " +
                "dos veces (WDFD). Los antiguos con una sola se siguen " +
                "leyendo. En otro dispositivo hacen falta las dos.",
               "With both set, new files and wdcat are encrypted twice " +
                "(WDFD). Old single-encrypted files still open. Both " +
                "are needed on another device."),
            color = Muted, fontSize = 13.sp)
        OutlinedTextField(chunk, { chunk = it.filter { c -> c.isDigit() } },
            label = { Text(t("Tamaño de trozo en MB (75 por defecto)",
                "Chunk size in MB (75 by default)")) },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(rotation, { rotation = it }, colors = SwitchDefaults.colors(
                        checkedTrackColor = IosGreen, checkedThumbColor = Color.White))
            Text(t("Repartir archivos en rotación entre canales",
                   "Rotate files across channels"), color = Ink)
        }
        Button(onClick = {
            saveSettings(); setStatus(t("Ajustes guardados", "Settings saved"))
            Toast.makeText(ctx, t("Ajustes guardados", "Settings saved"),
                Toast.LENGTH_SHORT).show()
        }) { Text(t("Guardar ajustes", "Save settings")) }

        Spacer(Modifier.height(18.dp))
        Text(t("Almacenamiento: canales, grupos y contactos", "Storage: channels, groups and contacts"), fontSize = 20.sp,
            fontWeight = FontWeight.Bold, color = Ink)
        Text(t("El primer canal (principal) guarda wdcat.bin y wdcat.json, " +
                "ambos cifrados: en el chat de Telegram no se lee ni la " +
                "estructura ni los nombres.",
               "The first (primary) channel stores wdcat.bin and wdcat.json, " +
                "both encrypted: neither structure nor names are readable " +
                "in the Telegram chat."),
            color = Muted, fontSize = 13.sp)
        for ((i, ch) in chats.withIndex()) {
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()) {
                Text((if (i == 0) "★ " else "") + ch.displayName + " · " + ch.kind,
                    color = Ink, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (i > 0) TextButton(onClick = {
                    val list = chats.toMutableList()
                    val item = list.removeAt(i); list.add(0, item)
                    chats = list; Store.saveChats(ctx, list)
                    Store.putLong(ctx, "primary_chat", item.chatId); changed()
                }) { Text(t("Principal", "Primary")) }
                TextButton(onClick = {
                    Store.putLong(ctx, "target_chat", ch.chatId)
                    setStatus(t("Destino: ${ch.title}", "Target: ${ch.title}"))
                }) { Text(t("Destino", "Target")) }
                TextButton(onClick = {
                    val list = chats.filter { it.chatId != ch.chatId }
                    chats = list; Store.saveChats(ctx, list); changed()
                }) { Text("✕") }
            }
        }
        Button(onClick = {
            saveSettings()
            bg(t("Leyendo canales, grupos y contactos…", "Reading chats…")) {
                if (!Td.ensure(ctx, 60_000))
                    throw Exception(t("Inicia sesión primero", "Log in first"))
                available = Td.listChats(50); chatAll = false
                "${available.size} " + t("chats disponibles", "chats available")
            }
        }, enabled = !busy) { Text(t("Añadir canal / grupo / contacto",
            "Add channel / group / contact")) }
        if (available.isNotEmpty()) {
            OutlinedTextField(chatFilter, { chatFilter = it },
                label = { Text(t("Filtrar canales, grupos y contactos",
                    "Filter channels, groups and contacts")) },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            val shown = available.filter { a ->
                chats.none { it.chatId == a.chatId } &&
                (chatFilter.isBlank() || a.title.contains(chatFilter, true) ||
                 a.kind.contains(chatFilter, true)) }
            for (ch in shown) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()) {
                    Checkbox(chatSel.contains(ch.chatId), { on ->
                        chatSel = if (on) chatSel + ch.chatId else chatSel - ch.chatId })
                    Text(ch.title + " · " + ch.kind,
                        color = Ink, modifier = Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (chatSel.isNotEmpty()) Button(onClick = {
                val add = available.filter { it.chatId in chatSel }
                val wasEmpty = chats.isEmpty()
                val list = chats + add
                chats = list; Store.saveChats(ctx, list)
                if (wasEmpty) Store.putLong(ctx, "primary_chat", add.first().chatId)
                chatSel = emptySet(); changed()
                setStatus(t("${add.size} almacenamiento(s) añadido(s)",
                    "${add.size} storage chat(s) added"))
            }) { Text("＋ " + t("Añadir seleccionados (${chatSel.size})",
                "Add selected (${chatSel.size})")) }
            if (!chatAll) OutlinedButton(onClick = {
                bg(t("Leyendo más chats…", "Reading more chats…")) {
                    available = Td.listChats(2000); chatAll = true
                    "${available.size} " + t("chats disponibles: filtra arriba",
                        "chats available: filter above")
                }
            }, enabled = !busy) { Text(t("＋ Más canales, contactos y grupos…",
                "＋ More channels, contacts and groups…")) }
        }
        Spacer(Modifier.height(14.dp))
        Button(onClick = { saveSettings(); sync() }, enabled = !busy) {
            Text(t("Sincronizar catálogo (wdcat)", "Sync catalog (wdcat)")) }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = {
            saveSettings()
            bg(t("Sincronizando todo…", "Syncing everything…")) {
                Service.resyncAll(ctx, catalog) { s ->
                    scope.launch { setStatus(s) } }
            }
        }, enabled = !busy) {
            Text(t("Sincronizar todo y reescribir cifrado",
                "Sync everything and rewrite encryption")) }
        Text(t("Resincroniza todo el contenido: lo que no esté " +
                "cifrado se cifra, y si pusiste una segunda " +
                "contraseña nueva o cambiaste alguna, se reescribe " +
                "todo con las nuevas contraseñas y se guarda en " +
                "el wdcat.",
               "Resyncs all content: unencrypted files get " +
                "encrypted, and if you set a new second password " +
                "or changed any, everything is rewritten with " +
                "the new passwords and saved in wdcat."),
            color = Muted, fontSize = 13.sp)
        Text("${catalog.nodes.size} " + t("elementos en el catálogo",
            "items in catalog"), color = Muted, fontSize = 13.sp)

        Spacer(Modifier.height(18.dp))
        Text(t("Copia cifrada", "Encrypted backup"), fontSize = 20.sp,
            fontWeight = FontWeight.Bold, color = Ink)
        Text(t("La copia lleva configuración, canales, contraseñas y " +
                "sesión, cifrada con contraseña. Al importar NO se toma " +
                "el historial de la copia: la nube se reconstruye " +
                "leyendo el wdcat del canal. Exportar guarda en " +
                "Descargas/cloudtel.cloudtel.",
               "The backup carries settings, channels, passwords and " +
                "session, encrypted with a password. Import does NOT " +
                "take the backup history: the cloud is rebuilt from " +
                "the channel wdcat. Export saves to " +
                "Downloads/cloudtel.cloudtel."),
            color = Muted, fontSize = 13.sp)
        Row {
            Button(onClick = {
                saveSettings()
                exportSel = chats.map { it.chatId }.toSet()
                exportPass = ""; showExport = true
            }, enabled = !busy) {
                Text(t("Exportar copia", "Export backup")) }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = {
                importPass = ""
                importLauncher.launch(arrayOf("*/*"))
            }, enabled = !busy) {
                Text(t("Importar copia", "Import backup")) }
        }
        Spacer(Modifier.height(24.dp))
        // Versión real del paquete instalado (versionName y
        // versionCode del APK), nunca un texto fijo.
        val pkg = remember {
            try {
                val info = ctx.packageManager
                    .getPackageInfo(ctx.packageName, 0)
                @Suppress("DEPRECATION")
                val code = if (Build.VERSION.SDK_INT >= 28)
                    info.longVersionCode
                else info.versionCode.toLong()
                (info.versionName ?: "?") to code
            } catch (e: Exception) { "?" to 0L }
        }
        Text("cloudtel ${pkg.first} (${pkg.second})",
            color = Muted, fontSize = 13.sp,
            modifier = Modifier.fillMaxWidth(),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(30.dp))
    }
    if (showExport) {
        AlertDialog(onDismissRequest = { showExport = false },
            title = { Text(t("Exportar copia cifrada", "Export encrypted backup")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(t("Se guardará en Descargas/cloudtel.cloudtel. " +
                            "Contraseña vacía = tu contraseña de cifrado.",
                           "It will be saved to Downloads/cloudtel.cloudtel. " +
                            "Empty password = your encryption password."),
                        fontSize = 13.sp)
                    PasswordField(exportPass, { exportPass = it },
                        t("Contraseña de la copia", "Backup password"))
                    Text(t("Canales a incluir:", "Channels to include:"),
                        fontWeight = FontWeight.Bold)
                    for (ch in chats) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(exportSel.contains(ch.chatId), { on ->
                                exportSel = if (on) exportSel + ch.chatId
                                    else exportSel - ch.chatId
                            })
                            Text(ch.title, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showExport = false
                    val sel = exportSel
                    val pwd = exportPass.ifEmpty { encPass }
                    bg(t("Exportando copia cifrada…", "Exporting backup…")) {
                        if (pwd.isEmpty()) throw Exception(t(
                            "Escribe una contraseña o pon la de cifrado en Ajustes",
                            "Type a password or set the encryption one"))
                        val dl = Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS)
                        dl.mkdirs()
                        val dest = File(dl, "cloudtel.cloudtel")
                        val r = CloudtelBackup.exportToFile(ctx, pwd, sel, dest)
                        t("Copia exportada y verificada en Descargas/" +
                            "cloudtel.cloudtel: ${r.channels} canal(es), " +
                            "${r.dirs} carpeta(s), ${r.files} archivo(s), " +
                            "${dest.length() / 1024} KB",
                          "Backup exported and verified to Downloads/" +
                            "cloudtel.cloudtel: ${r.channels} channel(s), " +
                            "${r.dirs} folder(s), ${r.files} file(s), " +
                            "${dest.length() / 1024} KB")
                    }
                }) { Text(t("Exportar", "Export")) }
            },
            dismissButton = {
                TextButton(onClick = { showExport = false }) {
                    Text(t("Cancelar", "Cancel")) }
            })
    }
    if (importUri != null) {
        AlertDialog(onDismissRequest = { importUri = null },
            title = { Text(t("Importar copia cifrada", "Import encrypted backup")) },
            text = {
                Column {
                    Text(t("Se restauran configuración, canales y sesión, " +
                            "y la nube se reconstruye desde el wdcat del " +
                            "canal, no del historial de la copia. Si la " +
                            "contraseña no es, no se toca nada.",
                           "Settings, channels and session are restored, " +
                            "and the cloud is rebuilt from the channel " +
                            "wdcat, not from the backup history. A wrong " +
                            "password changes nothing."),
                        fontSize = 13.sp)
                    PasswordField(importPass, { importPass = it },
                        t("Contraseña de la copia", "Backup password"))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val uri = importUri; importUri = null
                    val pwd = importPass.ifEmpty { encPass }
                    bg(t("Importando copia…", "Importing backup…")) {
                        if (uri == null) throw Exception("Sin archivo")
                        if (pwd.isEmpty()) throw Exception(t(
                            "Escribe la contraseña de la copia",
                            "Type the backup password"))
                        val input = ctx.contentResolver.openInputStream(uri)
                            ?: throw Exception(t("No se pudo abrir el archivo",
                                "Could not open the file"))
                        val r = input.use {
                            CloudtelBackup.importFromStream(ctx, it, pwd) { st ->
                                scope.launch { setStatus(st) } } }
                        scope.launch { reloadFromStore(); onImported() }
                        fun yn(b: Boolean) =
                            if (b) t("sí", "yes") else t("no", "no")
                        val detail = listOf(
                            t("teléfono ", "phone ") + yn(r.phoneImported),
                            t("contraseña de cifrado ",
                                "encryption password ") +
                                yn(r.passwordImported),
                            "api_id/api_hash " + yn(r.apiImported),
                            t("sesión ", "session ") +
                                if (r.hasSession)
                                    t("restaurada", "restored")
                                else t("sin sesión en la copia",
                                    "not in backup")
                        ).joinToString(", ")
                        t("Copia importada y verificada: " +
                            "${r.channels} canal(es) guardado(s), " +
                            "$detail. Nube desde el wdcat: " +
                            "${r.dirs} carpeta(s), ${r.files} archivo(s)" +
                            if (r.wdcatError.isNotEmpty())
                                ". ⚠ " + r.wdcatError else "",
                          "Backup imported and verified: " +
                            "${r.channels} channel(s) saved, $detail. " +
                            "Cloud from wdcat: ${r.dirs} folder(s), " +
                            "${r.files} file(s)" +
                            if (r.wdcatError.isNotEmpty())
                                ". ⚠ " + r.wdcatError else "")
                    }
                }) { Text(t("Importar", "Import")) }
            },
            dismissButton = {
                TextButton(onClick = { importUri = null }) {
                    Text(t("Cancelar", "Cancel")) }
            })
    }
}
