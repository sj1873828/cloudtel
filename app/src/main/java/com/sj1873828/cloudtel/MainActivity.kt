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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF38BDF8), background = Color(0xFF0F172A),
                surface = Color(0xFF1E293B), onBackground = Color.White,
                onSurface = Color.White)) { Root() }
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
    var screen by remember { mutableStateOf("files") }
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
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .statusBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("☁️ cloudtel", fontSize = 26.sp, fontWeight = FontWeight.Bold,
                color = Color.White, modifier = Modifier.weight(1f))
            if (busy) CircularProgressIndicator(Modifier.size(22.dp))
            TextButton(onClick = { sync() }) { Text("⟳ " + t("Sincronizar", "Sync")) }
            TextButton(onClick = {
                screen = if (screen == "settings") "files" else "settings"
            }) { Text(if (screen == "settings") "📁 " + t("Archivos", "Files")
                      else "⚙️ " + t("Ajustes", "Settings")) }
        }
        if (status.isNotEmpty()) Text(status, color = Color(0xFF7DD3FC), fontSize = 13.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        if (screen == "settings") {
            SettingsScreen(catalog, { m -> status = m }, { refresh++ }, { sync() },
                { catalog = Store.loadCatalog(ctx); refresh++ })
        } else {
            FilesScreen(catalog, currentId, { currentId = it }, showTrash,
                { showTrash = it }, refresh, busy,
                { label, publish, block -> run(label, publish, block) },
                { m -> status = m })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FilesScreen(
    catalog: Catalog, currentId: String, setCurrent: (String) -> Unit,
    showTrash: Boolean, setTrash: (Boolean) -> Unit, refresh: Int, busy: Boolean,
    run: (String, Boolean, suspend () -> String) -> Unit, setStatus: (String) -> Unit
) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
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

    val children = remember(catalog, currentId, query, sort, showTrash, refresh) {
        var list = if (showTrash) catalog.nodes.filter { it.trashed }
            else if (query.isNotBlank()) catalog.nodes.filter {
                !it.trashed && it.name.contains(query, ignoreCase = true) }
            else catalog.nodes.filter { it.parentId == currentId && !it.trashed }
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

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.horizontalScrollSafe()) {
            TextButton(onClick = { setTrash(false); setCurrent("root") }) {
                Text("🏠 " + t("Mi nube", "My cloud")) }
            if (showTrash) Text("› 🗑️ " + t("Papelera", "Trash"), color = Color.White)
            else for (n in pathOf(currentId)) {
                Text("›", color = Color.Gray)
                TextButton(onClick = { setCurrent(n.id) }) { Text(n.name) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it },
                placeholder = { Text("🔍 " + t("Buscar", "Search")) },
                singleLine = true, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(6.dp))
            TextButton(onClick = {
                sort = when (sort) { "name" -> "date"; "date" -> "size"; else -> "name" }
                Store.put(ctx, "sort", sort)
            }) { Text("⇅ " + when (sort) {
                "date" -> t("Fecha", "Date"); "size" -> t("Tamaño", "Size")
                else -> t("Nombre", "Name") }) }
            TextButton(onClick = { grid = !grid; Store.putBool(ctx, "grid", grid) }) {
                Text(if (grid) "☰" else "▦") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { uploadLauncher.launch(arrayOf("*/*")) }, enabled = !busy) {
                Text("⬆️ " + t("Subir", "Upload")) }
            Spacer(Modifier.width(6.dp))
            OutlinedButton(onClick = { newFolder = true }) {
                Text("📁＋ " + t("Carpeta", "Folder")) }
            Spacer(Modifier.width(6.dp))
            OutlinedButton(onClick = { setTrash(!showTrash) }) {
                Text("🗑️ " + t("Papelera", "Trash")) }
            if (busy) TextButton(onClick = { Service.cancelled = true }) {
                Text(t("Cancelar", "Cancel")) }
        }
        if (selecting) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${selected.size} " + t("seleccionado(s)", "selected"),
                color = Color.White, modifier = Modifier.weight(1f))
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
                    color = Color.Gray)
            }
        } else if (grid) {
            LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(children, key = { it.id }) { n ->
                    Card(Modifier.combinedClickable(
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
                            Text(iconFor(n), fontSize = 38.sp)
                            Text((if (n.id in selected) "☑ " else "") + n.name,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                fontSize = 13.sp)
                            Text(if (n.isDir) fmtSize(folderSize(n.id)) else fmtSize(n.size),
                                fontSize = 11.sp, color = Color.Gray)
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
                        Text(iconFor(n), fontSize = 30.sp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text((if (n.id in selected) "☑ " else "") +
                                (if (n.favorite) "★ " else "") + n.name,
                                color = Color.White, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text((if (n.isDir)
                                    "${catalog.nodes.count { it.parentId == n.id && !it.trashed }} " +
                                        t("elementos", "items") + " · " + fmtSize(folderSize(n.id))
                                  else fmtSize(n.size) + " · " +
                                    "${n.parts.size} " + t("trozo(s) cifrado(s)", "encrypted chunk(s)")) +
                                " · " + fmtDate(n.modifiedAt),
                                fontSize = 12.sp, color = Color.Gray)
                        }
                        TextButton(onClick = { menuFor = n }) { Text("⋮") }
                    }
                    HorizontalDivider(color = Color(0xFF334155))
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
                        catalog.nodes.add(Node(UUID.randomUUID().toString(),
                            currentId, name.trim(), true))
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
                        " · " + fmtDate(n.modifiedAt), color = Color.Gray, fontSize = 13.sp)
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
            color = Color.White)
        Text(t("Estado: ", "State: ") + Td.authState +
            if (Td.lastError.isNotEmpty()) " · ${Td.lastError}" else "",
            color = Color.Gray, fontSize = 13.sp)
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
            fontWeight = FontWeight.Bold, color = Color.White)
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
                   "Rotate files across channels"), color = Color.White)
        }
        Button(onClick = {
            saveSettings(); setStatus(t("Ajustes guardados", "Settings saved"))
            Toast.makeText(ctx, t("Ajustes guardados", "Settings saved"),
                Toast.LENGTH_SHORT).show()
        }) { Text("💾 " + t("Guardar ajustes", "Save settings")) }

        Spacer(Modifier.height(18.dp))
        Text(t("Almacenamiento: canales, grupos y contactos", "Storage: channels, groups and contacts"), fontSize = 20.sp,
            fontWeight = FontWeight.Bold, color = Color.White)
        Text(t("El primer canal (principal) guarda wdcat.bin y wdcat.json. " +
                "wdcat.json va en claro para servidor WebDAV: los nombres se ven, " +
                "los archivos siguen cifrados .bin.",
               "The first (primary) channel stores wdcat.bin and wdcat.json. " +
                "wdcat.json is plain for a WebDAV server: names are visible, " +
                "files stay encrypted .bin."),
            color = Color.Gray, fontSize = 13.sp)
        for ((i, ch) in chats.withIndex()) {
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()) {
                Text((if (i == 0) "⭐ " else when (ch.kind) { "grupo" -> "👥 "; "contacto" -> "👤 "; else -> "📢 " }) + ch.displayName + " · " + ch.kind,
                    color = Color.White, modifier = Modifier.weight(1f),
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
                        color = Color.White, modifier = Modifier.weight(1f),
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
            "items in catalog"), color = Color.Gray, fontSize = 13.sp)

        Spacer(Modifier.height(18.dp))
        Text(t("Copia cifrada", "Encrypted backup"), fontSize = 20.sp,
            fontWeight = FontWeight.Bold, color = Color.White)
        Text(t("Como en mediatel: la copia lleva configuración, canales, " +
                "catálogo de carpetas y archivos y la sesión de Telegram, " +
                "cifrada con contraseña. Exportar guarda directamente en " +
                "Descargas/cloudtel.cloudtel.",
               "Like mediatel: the backup carries settings, channels, the " +
                "folder/file catalog and the Telegram session, encrypted " +
                "with a password. Export saves straight to " +
                "Downloads/cloudtel.cloudtel."),
            color = Color.Gray, fontSize = 13.sp)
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
