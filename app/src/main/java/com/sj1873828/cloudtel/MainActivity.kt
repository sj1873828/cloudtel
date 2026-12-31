package com.sj1873828.cloudtel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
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
private fun fmtDate(ts: Long): String =
    if (ts <= 0) "" else SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(ts))
private val Blue = Color(0xFF2F7CF6)
private val Lilac = Color(0xFF9B7EDE)
private val Ink = Color(0xFF16233B)
private val Muted = Color(0xFF7A8799)
private val CardBg = Color(0xFFF4F8FE)
private val LilacBg = Color(0xFFEFF0FE)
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
        else -> SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(ts))
    }
}
private fun chatIcon(kind: String) = when (kind) {
    "grupo" -> "👥"; "contacto" -> "👤"; else -> "📢" }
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
@Composable
private fun CloudLogo(size: Int = 44) {
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Text("☁️", fontSize = (size * 0.72).sp)
        Text("☁️", fontSize = (size * 0.45).sp, color = Lilac,
            modifier = Modifier.align(Alignment.BottomEnd))
    }
}
@Composable
private fun NodeIcon(n: Node, size: Int = 52) {
    val bg = when {
        n.isDir -> FolderColors[(n.name.hashCode() and 0x7fffffff) % FolderColors.size]
        extOf(n) == "pdf" -> Color(0xFFF0524F)
        extOf(n) in setOf("ppt","pptx","key","odp") -> Color(0xFFF5A623)
        extOf(n) in setOf("xls","xlsx","csv","ods") -> Color(0xFF3FBF7F)
        isMedia(n) -> Lilac
        extOf(n) in setOf("zip","rar","7z","tar","gz") -> Color(0xFF8A94A6)
        else -> Blue
    }
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(14.dp)).background(bg),
        contentAlignment = Alignment.Center) {
        Text(iconFor(n), fontSize = (size * 0.5).sp)
    }
}
@Composable
private fun StorageRing(pct: Int) {
    Box(Modifier.size(118.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 15.dp.toPx()
            drawArc(Color(0xFFE8EEF7), -90f, 360f, false,
                style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(Blue, -90f, 360f * pct / 100f, false,
                style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(Lilac, -90f + 360f * pct / 100f, 28f, false,
                style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Text("$pct%", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ink)
    }
}
private fun iconFor(n: Node): String {
    if (n.isDir) return "📁"
    val ext = n.name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic" -> "🖼️"
        "mp4", "mkv", "avi", "mov", "webm" -> "🎬"
        "mp3", "flac", "ogg", "wav", "m4a" -> "🎵"
        "pdf" -> "📕"
        "zip", "rar", "7z", "tar", "gz" -> "🗜️"
        "doc", "docx", "odt", "txt", "md" -> "📄"
        "xls", "xlsx", "csv" -> "📊"
        "apk" -> "🤖"
        else -> "📄"
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(
                primary = Blue, background = Color.White,
                surface = Color.White, onBackground = Ink,
                onSurface = Ink, surfaceVariant = CardBg,
                onSurfaceVariant = Muted, outline = Color(0xFFDCE6F2))) { Root() }
        }
    }
}

@Composable
private fun Root() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var catalog by remember { mutableStateOf(Store.loadCatalog(ctx)) }
    var refresh by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var screen by remember { mutableStateOf("home") }
    var activeChat by remember { mutableLongStateOf(Store.getLong(ctx, "active_chat", 0)) }
    var homeQuery by remember { mutableStateOf("") }
    var currentId by remember { mutableStateOf("root") }
    var showTrash by remember { mutableStateOf(false) }
    var crash by remember { mutableStateOf(CrashLog.last(ctx)) }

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
            } catch (e: Exception) {
                status = "⚠ ${e.message}"; toast(status)
            }
            busy = false; refresh++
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
            Thread { Td.ensure(ctx, 30_000) }.start()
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
    }
    Column(Modifier.fillMaxSize().background(Color.White).statusBarsPadding()) {
        if (status.isNotEmpty()) Row(Modifier.fillMaxWidth()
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
                            Text("👤", fontSize = 22.sp) }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(t("Perfil", "Profile"), fontSize = 28.sp,
                                fontWeight = FontWeight.Bold, color = Ink)
                            Text(t("Cuenta, cifrado y almacenamientos",
                                   "Account, encryption and storages"),
                                color = Muted, fontSize = 14.sp)
                        }
                    }
                    SettingsScreen(catalog, { m -> status = m }, { refresh++ },
                        { sync() }, { catalog = Store.loadCatalog(ctx); refresh++ })
                }
                "home" -> HomeScreen(catalog, activeChat, { selectStorage(it) },
                    homeQuery, { homeQuery = it }, refresh, busy,
                    { label, publish, block -> run(label, publish, block) },
                    { m -> status = m }, { sync() },
                    { screen = "files" }, { id -> currentId = id; screen = "files" })
                "fav" -> FilesScreen(catalog, currentId, { currentId = it },
                    showTrash, { showTrash = it }, refresh, busy,
                    { label, publish, block -> run(label, publish, block) },
                    { m -> status = m }, activeChat, { selectStorage(it) },
                    true, homeQuery)
                else -> FilesScreen(catalog, currentId, { currentId = it },
                    showTrash, { showTrash = it }, refresh, busy,
                    { label, publish, block -> run(label, publish, block) },
                    { m -> status = m }, activeChat, { selectStorage(it) },
                    false, homeQuery)
            }
        }
        Row(Modifier.fillMaxWidth().background(Color.White)
            .border(1.dp, Color(0xFFEDF2F9)).padding(vertical = 8.dp)) {
            for ((id, icon, label) in listOf(
                Triple("home", "🏠", t("Inicio", "Home")),
                Triple("files", "📁", t("Archivos", "Files")),
                Triple("fav", "⭐", t("Favoritos", "Favorites")),
                Triple("settings", "👤", t("Perfil", "Profile")))) {
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .clickable { screen = id; if (id == "files") showTrash = false }
                    .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(icon, fontSize = 22.sp)
                    Text(label, fontSize = 12.sp,
                        color = if (screen == id) Blue else Muted,
                        fontWeight = if (screen == id) FontWeight.Bold
                                     else FontWeight.Normal)
                }
            }
        }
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
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
        .background(CardBg).clickable { open = true }.padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CloudLogo(36)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(t("Almacenamiento activo", "Active storage"),
                    fontSize = 12.sp, color = Muted)
                Text(if (active == null) t("☁️ Todos los almacenamientos",
                        "☁️ All storages")
                     else chatIcon(active.kind) + " " + active.displayName +
                        " · " + active.kind +
                        if (active.chatId == primary) " · ⭐ " +
                            t("principal", "primary") else "",
                    fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (active == null) t(
                        "Ves todo; las subidas van al destino de Ajustes",
                        "You see everything; uploads use the Settings target")
                     else t("Ves este almacenamiento y las subidas van a él",
                            "You see this storage and uploads go to it"),
                    fontSize = 12.sp, color = Muted)
            }
            Text("⌄", fontSize = 22.sp, color = Blue)
        }
    }
    if (open) {
        AlertDialog(onDismissRequest = { open = false },
            title = { Text(t("Cambiar almacenamiento", "Switch storage")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(t("Elige el canal, grupo o contacto donde ver y " +
                            "guardar tus archivos. El principal ⭐ guarda " +
                            "wdcat.bin y wdcat.json al sincronizar.",
                           "Choose the channel, group or contact to view " +
                            "and store files. The primary ⭐ stores " +
                            "wdcat.bin and wdcat.json on sync."),
                        fontSize = 13.sp, color = Muted)
                    MenuItem((if (activeChat == 0L) "✓ " else "") + "☁️ " +
                        t("Todos los almacenamientos", "All storages")) {
                        selectStorage(0); open = false }
                    for (ch in chats) {
                        val count = catalog.nodes.count {
                            !it.isDir && !it.trashed &&
                                belongsTo(catalog, it, ch.chatId) }
                        val bytes = catalog.nodes.filter {
                            !it.isDir && !it.trashed &&
                                belongsTo(catalog, it, ch.chatId) }.sumOf { it.size }
                        MenuItem((if (activeChat == ch.chatId) "✓ " else "") +
                            chatIcon(ch.kind) + " " + ch.displayName + " · " +
                            ch.kind +
                            (if (ch.chatId == primary) " · ⭐ " +
                                t("principal", "primary") else "") +
                            "\n$count " + t("archivos", "files") + " · " +
                            fmtSize(bytes)) {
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
private fun HomeScreen(
    catalog: Catalog, activeChat: Long, selectStorage: (Long) -> Unit,
    query: String, setQuery: (String) -> Unit, refresh: Int, busy: Boolean,
    run: (String, Boolean, suspend () -> String) -> Unit,
    setStatus: (String) -> Unit, sync: () -> Unit, goFiles: () -> Unit,
    openFolder: (String) -> Unit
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
    val files = remember(catalog, activeChat, query, refresh) {
        catalog.nodes.filter { !it.trashed && belongsTo(catalog, it, activeChat) &&
            (query.isBlank() || it.name.contains(query, true)) }
    }
    val recents = files.sortedByDescending { it.modifiedAt }.take(5)
    val allFiles = files.filter { !it.isDir }
    val mediaBytes = allFiles.filter { isMedia(it) }.sumOf { it.size }
    val otherBytes = allFiles.filter { !isMedia(it) }.sumOf { it.size }
    val total = mediaBytes + otherBytes
    val pct = if (total > 0) (mediaBytes * 100 / total).toInt() else 0
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 14.dp)) {
                CloudLogo(52)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t("Nube", "Cloud"), fontSize = 32.sp,
                        fontWeight = FontWeight.Bold, color = Ink)
                    Text("cloudtel · " + t("Tus archivos, siempre contigo",
                        "Your files, always with you"), color = Muted)
                }
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(50))
                    .background(Color(0xFFE3EEFD)).clickable { plusMenu = true },
                    contentAlignment = Alignment.Center) {
                    Text("＋", fontSize = 24.sp, color = Blue,
                        fontWeight = FontWeight.Bold) }
            }
        }
        item {
            OutlinedTextField(query, setQuery, singleLine = true,
                placeholder = { Text("🔍 " + t("Buscar archivos, carpetas...",
                    "Search files, folders...")) },
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = Color(0xFFF1F4F9),
                    focusedContainerColor = Color(0xFFF1F4F9),
                    unfocusedBorderColor = Color.Transparent,
                    focusedBorderColor = Blue),
                modifier = Modifier.fillMaxWidth())
        }
        item { StorageSelector(catalog, activeChat, selectStorage, refresh) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t("Archivos recientes", "Recent files"), fontSize = 20.sp,
                    fontWeight = FontWeight.Bold, color = Ink,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = goFiles) {
                    Text(t("Ver todos", "See all") + " ›", color = Blue) }
            }
        }
        if (recents.isEmpty()) item {
            Text(t("Todavía no hay archivos aquí. Toca ＋ para subir.",
                   "No files here yet. Tap ＋ to upload."), color = Muted)
        }
        items(recents, key = { it.id }) { n ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(CardBg)
                .clickable { if (n.isDir) openFolder(n.id) else goFiles() }
                .padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                NodeIcon(n)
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
                Text("⋮", color = Muted, fontSize = 20.sp)
            }
        }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(CardBg).padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t("Almacenamiento", "Storage"), fontSize = 19.sp,
                        fontWeight = FontWeight.Bold, color = Ink,
                        modifier = Modifier.weight(1f))
                    Text(fmtSize(total) + " " + t("en Telegram", "on Telegram"),
                        color = Muted, fontSize = 13.sp)
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StorageRing(pct)
                    Spacer(Modifier.width(18.dp))
                    Column(Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        for ((color, label, bytes) in listOf(
                            Triple(Blue, t("Archivos", "Files"), otherBytes),
                            Triple(Lilac, t("Fotos y vídeos", "Photos and videos"),
                                mediaBytes),
                            Triple(Color(0xFFD7E0EE),
                                t("Total usado", "Total used"), total))) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(11.dp)
                                    .clip(RoundedCornerShape(50)).background(color))
                                Spacer(Modifier.width(8.dp))
                                Text(label, color = Ink, fontSize = 14.sp,
                                    modifier = Modifier.weight(1f))
                                Text(fmtSize(bytes), color = Muted, fontSize = 14.sp)
                            }
                        }
                        Text("${allFiles.size} " + t("archivos · anillo: % de " +
                            "fotos y vídeos", "files · ring: % photos and videos"),
                            color = Muted, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { sync() }, enabled = !busy) {
                    Text("⟳ " + t("Sincronizar wdcat del principal ⭐",
                        "Sync primary ⭐ wdcat"), color = Blue) }
            }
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
                Text("›", fontSize = 24.sp, color = Lilac)
            }
            Spacer(Modifier.height(10.dp))
        }
    }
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
    run {
        val all = catalog.nodes.filter { !it.isDir && !it.trashed &&
            belongsTo(catalog, it, activeChat) }
        val totalB = all.sumOf { it.size }
        val mediaB = all.filter { isMedia(it) }.sumOf { it.size }
        val pctB = if (totalB > 0) (mediaB * 100 / totalB).toInt() else 0
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(CardBg).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CloudLogo(36)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(t("Almacenamiento", "Storage"), fontWeight = FontWeight.Bold,
                    color = Ink)
                Text(fmtSize(totalB) + " " + t("en Telegram", "on Telegram"),
                    color = Muted, fontSize = 13.sp)
            }
            Box(Modifier.width(110.dp).height(8.dp)
                .clip(RoundedCornerShape(50)).background(Color(0xFFDCE6F2))) {
                Box(Modifier.fillMaxHeight()
                    .fillMaxWidth(pctB / 100f).background(Blue)) }
            Spacer(Modifier.width(10.dp))
            Text("$pctB%", color = Muted)
        }
        Spacer(Modifier.height(10.dp))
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FilesScreen(
    catalog: Catalog, currentId: String, setCurrent: (String) -> Unit,
    showTrash: Boolean, setTrash: (Boolean) -> Unit, refresh: Int, busy: Boolean,
    run: (String, Boolean, suspend () -> String) -> Unit, setStatus: (String) -> Unit,
    activeChat: Long = 0, selectStorage: (Long) -> Unit = {},
    onlyFavorites: Boolean = false, initialQuery: String = ""
) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf(initialQuery) }
    var sort by remember { mutableStateOf(Store.get(ctx, "sort", "name")) }
    var grid by remember { mutableStateOf(Store.getBool(ctx, "grid", false)) }
    var selecting by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    var menuFor by remember { mutableStateOf<Node?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var renameFor by remember { mutableStateOf<Node?>(null) }
    var moveFor by remember { mutableStateOf<List<Node>?>(null) }
    var confirmDelete by remember { mutableStateOf<List<Node>?>(null) }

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
                catalog.nodes.add(node); count++
            }
            t("$count archivo(s) subido(s) cifrado(s)", "$count file(s) uploaded encrypted")
        }
    }

    BackHandler(enabled = currentId != "root" || selecting || showTrash) {
        when {
            selecting -> { selecting = false; selected.clear() }
            showTrash -> setTrash(false)
            else -> setCurrent(node(currentId)?.parentId ?: "root")
        }
    }

    val children = remember(catalog, currentId, query, sort, showTrash, refresh, activeChat, onlyFavorites) {
        var list = if (showTrash) catalog.nodes.filter { it.trashed }
            else if (onlyFavorites) catalog.nodes.filter {
                !it.trashed && it.favorite }
            else if (query.isNotBlank()) catalog.nodes.filter {
                !it.trashed && it.name.contains(query, ignoreCase = true) }
            else catalog.nodes.filter { it.parentId == currentId && !it.trashed }
        if (activeChat != 0L) list = list.filter {
            belongsTo(catalog, it, activeChat) }
        list = when (sort) {
            "date" -> list.sortedWith(compareByDescending<Node> { it.isDir }
                .thenByDescending { it.modifiedAt })
            "size" -> list.sortedWith(compareByDescending<Node> { it.isDir }
                .thenByDescending { if (it.isDir) folderSize(it.id) else it.size })
            else -> list.sortedWith(compareByDescending<Node> { it.isDir }
                .thenBy { it.name.lowercase() })
        }
        list
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 14.dp)) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(50))
                .background(LilacBg), contentAlignment = Alignment.Center) {
                Text("👤", fontSize = 22.sp) }
            Spacer(Modifier.width(12.dp))
            Text(if (onlyFavorites) t("Favoritos", "Favorites")
                 else t("Archivos", "Files"), fontSize = 30.sp,
                fontWeight = FontWeight.Bold, color = Ink,
                modifier = Modifier.weight(1f))
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(50))
                .background(Color(0xFFE3EEFD))
                .clickable { query = if (query.isEmpty()) " " else "" },
                contentAlignment = Alignment.Center) {
                Text("🔍", fontSize = 20.sp) }
        }
        Spacer(Modifier.height(8.dp))
        StorageSelector(catalog, activeChat, selectStorage, refresh)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("🏠", fontSize = 18.sp)
            TextButton(onClick = { setTrash(false); setCurrent("root") }) {
                Text(t("Mi unidad", "My drive"), color = Muted) }
            if (showTrash) Text("› 🗑️ " + t("Papelera", "Trash"), color = Ink)
            else for (n in pathOf(currentId)) {
                Text("›", color = Muted)
                TextButton(onClick = { setCurrent(n.id) }) {
                    Text(n.name, color = Ink) }
            }
        }
        OutlinedTextField(query.trimStart(), { query = it }, singleLine = true,
            placeholder = { Text("🔍 " + t("Buscar archivos, carpetas...",
                "Search files, folders...")) },
            shape = RoundedCornerShape(24.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = Color(0xFFF1F4F9),
                focusedContainerColor = Color(0xFFF1F4F9),
                unfocusedBorderColor = Color.Transparent,
                focusedBorderColor = Blue),
            modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clip(RoundedCornerShape(22.dp))
                .background(Color(0xFFF1F4F9)).padding(4.dp)) {
                for ((isGrid, icon) in listOf(false to "☰", true to "▦")) {
                    Box(Modifier.clip(RoundedCornerShape(18.dp))
                        .background(if (grid == isGrid) Color.White
                                    else Color.Transparent)
                        .clickable { grid = isGrid
                            Store.putBool(ctx, "grid", grid) }
                        .padding(horizontal = 16.dp, vertical = 7.dp)) {
                        Text(icon, color = if (grid == isGrid) Blue else Muted,
                            fontSize = 17.sp) }
                }
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.clip(RoundedCornerShape(22.dp))
                .background(Color(0xFFF1F4F9)).clickable {
                    sort = when (sort) { "date" -> "name"; "name" -> "size"
                        else -> "date" }
                    Store.put(ctx, "sort", sort)
                }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("◷ " + when (sort) {
                    "date" -> t("Recientes", "Recent")
                    "size" -> t("Tamaño", "Size")
                    else -> t("Nombre", "Name") } + " ⌄", color = Ink) }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { uploadLauncher.launch(arrayOf("*/*")) },
                enabled = !busy, shape = RoundedCornerShape(22.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Blue)) {
                Text("⬆️ " + t("Subir", "Upload")) }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { newFolder = true },
                shape = RoundedCornerShape(22.dp)) {
                Text("📁＋ " + t("Carpeta", "Folder"), color = Blue) }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { setTrash(!showTrash) },
                shape = RoundedCornerShape(22.dp)) {
                Text("🗑️ " + t("Papelera", "Trash"), color = Blue) }
        }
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
        if (children.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (showTrash) t("Papelera vacía", "Trash is empty")
                     else t("Carpeta vacía. Sube un archivo o crea una carpeta.",
                            "Empty folder. Upload a file or create a folder."),
                    color = Muted)
            }
        } else if (grid) {
            LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(children, key = { it.id }) { n ->
                    Card(colors = CardDefaults.cardColors(containerColor = CardBg),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.combinedClickable(
                        onClick = {
                            if (selecting) {
                                if (n.id in selected) selected.remove(n.id) else selected.add(n.id)
                            } else if (n.isDir && !showTrash) setCurrent(n.id)
                            else menuFor = n
                        },
                        onLongClick = {
                            selecting = true
                            if (n.id !in selected) selected.add(n.id)
                        })) {
                        Column(Modifier.padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            NodeIcon(n, 56)
                            Text((if (n.id in selected) "☑ " else "") + n.name,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                fontSize = 13.sp)
                            Text(if (n.isDir) fmtSize(folderSize(n.id)) else fmtSize(n.size),
                                fontSize = 11.sp, color = Muted)
                        }
                    }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(children, key = { it.id }) { n ->
                    Row(Modifier.fillMaxWidth()
                        .combinedClickable(
                            onClick = {
                                if (selecting) {
                                    if (n.id in selected) selected.remove(n.id)
                                    else selected.add(n.id)
                                } else if (n.isDir && !showTrash) setCurrent(n.id)
                                else menuFor = n
                            },
                            onLongClick = {
                                selecting = true
                                if (n.id !in selected) selected.add(n.id)
                            })
                        .padding(vertical = 10.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        NodeIcon(n)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text((if (n.id in selected) "☑ " else "") +
                                (if (n.favorite) "★ " else "") + n.name,
                                color = Ink, fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text(if (n.isDir) t("Modificado ", "Modified ") +
                                    relDate(n.modifiedAt).lowercase() + " · " +
                                    fmtSize(folderSize(n.id))
                                  else fmtSize(n.size) + " · " +
                                    relDate(n.modifiedAt),
                                fontSize = 13.sp, color = Muted)
                        }
                        TextButton(onClick = { menuFor = n }) { Text("⋮", color = Muted, fontSize = 20.sp) }
                    }
                    HorizontalDivider(color = Color(0xFFEDF2F9))
                }
            }
        }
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
                        n.name = name.trim(); n.modifiedAt = System.currentTimeMillis()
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
                            moving.forEach { it.parentId = "root"
                                it.modifiedAt = System.currentTimeMillis() }
                            moveFor = null; selecting = false; selected.clear()
                            run(t("Guardando…", "Saving…"), true) {
                                t("Movido a Mi nube", "Moved to My cloud") }
                        }) { Text("🏠 " + t("Mi nube", "My cloud")) }
                    }
                    items(dests, key = { it.id }) { d ->
                        TextButton(onClick = {
                            moving.forEach { it.parentId = d.id
                                it.modifiedAt = System.currentTimeMillis() }
                            moveFor = null; selecting = false; selected.clear()
                            run(t("Guardando…", "Saving…"), true) {
                                t("Movido a ${d.name}", "Moved to ${d.name}") }
                        }) { Text("📁 " + pathOf(d.id).joinToString(" / ") { it.name }) }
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
            title = { Text(iconFor(n) + " " + n.name, maxLines = 2,
                overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text((if (n.isDir) fmtSize(folderSize(n.id)) else fmtSize(n.size)) +
                        " · " + fmtDate(n.modifiedAt), color = Muted, fontSize = 13.sp)
                    if (!n.isDir && !n.trashed) {
                        MenuItem("⬇️ " + t("Descargar a Descargas", "Download to Downloads")) {
                            menuFor = null
                            run(t("Descargando…", "Downloading…"), false) {
                                val dir = Environment.getExternalStoragePublicDirectory(
                                    Environment.DIRECTORY_DOWNLOADS)
                                val out = File(dir, n.name)
                                Service.download(ctx, n, out) { s -> setStatus(s) }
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
                    if (!n.trashed) {
                        MenuItem("✏️ " + t("Renombrar", "Rename")) {
                            menuFor = null; renameFor = n }
                        MenuItem("📦 " + t("Mover a…", "Move to…")) {
                            menuFor = null; moveFor = listOf(n) }
                        MenuItem(if (n.favorite) "★ " + t("Quitar favorito", "Unfavorite")
                                 else "☆ " + t("Favorito", "Favorite")) {
                            n.favorite = !n.favorite; menuFor = null
                            run(t("Guardando…", "Saving…"), true) {
                                t("Guardado", "Saved") }
                        }
                        MenuItem("🗑️ " + t("Mover a la papelera", "Move to trash")) {
                            (listOf(n) + descendants(n.id)).forEach { it.trashed = true }
                            menuFor = null
                            run(t("Guardando…", "Saving…"), true) {
                                t("En la papelera", "In trash") }
                        }
                    } else {
                        MenuItem("♻️ " + t("Restaurar", "Restore")) {
                            (listOf(n) + descendants(n.id)).forEach { it.trashed = false }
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
}

@Composable
private fun MenuItem(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.fillMaxWidth()) }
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

    fun bg(label: String, block: () -> String) {
        if (busy) return; busy = true; setStatus(label)
        scope.launch {
            try {
                val msg = withContext(Dispatchers.IO) { block() }
                setStatus(msg); Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                setStatus("⚠ ${e.message}")
                Toast.makeText(ctx, "⚠ ${e.message}", Toast.LENGTH_LONG).show()
            }
            busy = false; authTick++; changed()
        }
    }
    fun saveSettings() {
        Store.putSecret(ctx, "api_id", apiId.trim())
        Store.putSecret(ctx, "api_hash", apiHash.trim())
        Store.putSecret(ctx, "phone", phone.trim())
        Store.putSecret(ctx, "encryption_password", encPass)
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
        OutlinedTextField(apiHash, { apiHash = it }, label = { Text("api_hash") },
            singleLine = true, visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth())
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
        OutlinedTextField(tgPass, { tgPass = it },
            label = { Text(t("Contraseña Telegram (2FA, si la pide)",
                "Telegram password (2FA, if asked)")) },
            singleLine = true, visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth())
        Button(onClick = {
            bg(t("Comprobando…", "Checking…")) {
                Td.submitPassword(tgPass); Thread.sleep(1500)
                t("Estado: ", "State: ") + Td.authState }
        }, enabled = !busy) { Text(t("Enviar contraseña", "Send password")) }

        Spacer(Modifier.height(18.dp))
        Text(t("Cifrado y troceado", "Encryption and chunking"), fontSize = 20.sp,
            fontWeight = FontWeight.Bold, color = Ink)
        OutlinedTextField(encPass, { encPass = it },
            label = { Text(t("Contraseña de cifrado (todos los archivos .bin)",
                "Encryption password (all .bin files)")) },
            singleLine = true, visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth())
        OutlinedTextField(chunk, { chunk = it.filter { c -> c.isDigit() } },
            label = { Text(t("Tamaño de trozo en MB (75 por defecto)",
                "Chunk size in MB (75 by default)")) },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(rotation, { rotation = it })
            Text(t("Repartir archivos en rotación entre canales",
                   "Rotate files across channels"), color = Ink)
        }
        Button(onClick = {
            saveSettings(); setStatus(t("Ajustes guardados", "Settings saved"))
            Toast.makeText(ctx, t("Ajustes guardados", "Settings saved"),
                Toast.LENGTH_SHORT).show()
        }) { Text("💾 " + t("Guardar ajustes", "Save settings")) }

        Spacer(Modifier.height(18.dp))
        Text(t("Almacenamiento: canales, grupos y contactos", "Storage: channels, groups and contacts"), fontSize = 20.sp,
            fontWeight = FontWeight.Bold, color = Ink)
        Text(t("El primer canal (principal) guarda wdcat.bin y wdcat.json. " +
                "wdcat.json va en claro para servidor WebDAV: los nombres se ven, " +
                "los archivos siguen cifrados .bin.",
               "The first (primary) channel stores wdcat.bin and wdcat.json. " +
                "wdcat.json is plain for a WebDAV server: names are visible, " +
                "files stay encrypted .bin."),
            color = Muted, fontSize = 13.sp)
        for ((i, ch) in chats.withIndex()) {
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()) {
                Text((if (i == 0) "⭐ " else when (ch.kind) { "grupo" -> "👥 "; "contacto" -> "👤 "; else -> "📢 " }) + ch.displayName + " · " + ch.kind,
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
                label = { Text(t("🔍 Filtrar canales, grupos y contactos",
                    "🔍 Filter channels, groups and contacts")) },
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
                    Text(when (ch.kind) { "grupo" -> "👥 "; "contacto" -> "👤 ";
                        else -> "📢 " } + ch.title + " · " + ch.kind,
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
            Text("⟳ " + t("Sincronizar catálogo (wdcat)", "Sync catalog (wdcat)")) }
        Text("${catalog.nodes.size} " + t("elementos en el catálogo",
            "items in catalog"), color = Muted, fontSize = 13.sp)

        Spacer(Modifier.height(18.dp))
        Text(t("Copia cifrada", "Encrypted backup"), fontSize = 20.sp,
            fontWeight = FontWeight.Bold, color = Ink)
        Text(t("Como en mediatel: la copia lleva configuración, canales, " +
                "catálogo de carpetas y archivos y la sesión de Telegram, " +
                "cifrada con contraseña. Exportar guarda directamente en " +
                "Descargas/cloudtel.cloudtel.",
               "Like mediatel: the backup carries settings, channels, the " +
                "folder/file catalog and the Telegram session, encrypted " +
                "with a password. Export saves straight to " +
                "Downloads/cloudtel.cloudtel."),
            color = Muted, fontSize = 13.sp)
        Row {
            Button(onClick = {
                saveSettings()
                exportSel = chats.map { it.chatId }.toSet()
                exportPass = ""; showExport = true
            }, enabled = !busy) {
                Text("⬆ " + t("Exportar copia", "Export backup")) }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = {
                importPass = ""
                importLauncher.launch(arrayOf("*/*"))
            }, enabled = !busy) {
                Text("⬇ " + t("Importar copia", "Import backup")) }
        }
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
                    OutlinedTextField(exportPass, { exportPass = it },
                        label = { Text(t("Contraseña de la copia",
                            "Backup password")) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth())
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
                    Text(t("Se restauran configuración, canales, catálogo y " +
                            "sesión. Si la contraseña no es, no se toca nada.",
                           "Settings, channels, catalog and session are " +
                            "restored. A wrong password changes nothing."),
                        fontSize = 13.sp)
                    OutlinedTextField(importPass, { importPass = it },
                        label = { Text(t("Contraseña de la copia",
                            "Backup password")) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth())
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
                            CloudtelBackup.importFromStream(ctx, it, pwd) }
                        scope.launch {
                            apiId = Store.secret(ctx, "api_id")
                            apiHash = Store.secret(ctx, "api_hash")
                            phone = Store.secret(ctx, "phone")
                            encPass = Store.secret(ctx, "encryption_password")
                            chunk = Service.chunkMb(ctx).toString()
                            rotation = Store.getBool(ctx, "rotation", false)
                            chats = Store.chats(ctx)
                            onImported()
                        }
                        t("Copia importada: ${r.channels} canal(es), " +
                            "${r.dirs} carpeta(s), ${r.files} archivo(s)" +
                            if (r.hasSession) ". Sesión restaurada: si " +
                                "Telegram pide código, ciérrala y ábrela de nuevo."
                            else "",
                          "Backup imported: ${r.channels} channel(s), " +
                            "${r.dirs} folder(s), ${r.files} file(s)" +
                            if (r.hasSession) ". Session restored: if " +
                                "Telegram asks for a code, restart the app."
                            else "")
                    }
                }) { Text(t("Importar", "Import")) }
            },
            dismissButton = {
                TextButton(onClick = { importUri = null }) {
                    Text(t("Cancelar", "Cancel")) }
            })
    }
}
