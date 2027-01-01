package com.sj1873828.cloudtel

import android.content.Context
import android.os.Environment
import android.webkit.MimeTypeMap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

// Copia de carpetas locales a Telegram y sincronización
// bidireccional carpeta del móvil <-> carpeta de la nube
// (Ángel, 2027-01-01). El wdcat se relee antes de cada
// operación y se republica al terminar (y por tandas en
// copias largas), para que otro dispositivo vea la estructura.
data class SyncPair(
    val cloudId: String,
    val localPath: String,
    var lastSync: Long = 0,
    var state: JSONObject = JSONObject()
)

object FolderSync {
    // ---------- pares guardados en el dispositivo ----------
    fun pairs(ctx: Context): MutableList<SyncPair> {
        val out = mutableListOf<SyncPair>()
        try {
            val a = JSONArray(Store.get(ctx, "sync_pairs", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(SyncPair(o.str("cloudId", "root"), o.str("localPath"),
                    o.optLong("lastSync"), o.optJSONObject("state") ?: JSONObject()))
            }
        } catch (e: Exception) { }
        return out.filter { it.localPath.isNotEmpty() }.toMutableList()
    }
    fun savePairs(ctx: Context, list: List<SyncPair>) {
        Store.put(ctx, "sync_pairs", JSONArray().apply {
            list.forEach { p -> put(JSONObject()
                .put("cloudId", p.cloudId).put("localPath", p.localPath)
                .put("lastSync", p.lastSync).put("state", p.state)) }
        }.toString())
    }
    fun pairForCloud(ctx: Context, cloudId: String): SyncPair? =
        pairs(ctx).firstOrNull { it.cloudId == cloudId }
    fun pairForLocal(ctx: Context, path: String): SyncPair? {
        val canon = try { File(path).canonicalPath } catch (e: Exception) { path }
        return pairs(ctx).firstOrNull {
            (try { File(it.localPath).canonicalPath } catch (e: Exception) { it.localPath }) == canon
        }
    }
    private fun cloudAncestor(catalog: Catalog, ancestor: String, id: String): Boolean {
        if (ancestor == "root") return true
        var cur = catalog.nodes.find { it.id == id }
        while (cur != null) {
            if (cur.id == ancestor) return true
            cur = catalog.nodes.find { it.id == cur.parentId }
        }
        return false
    }
    fun addPair(ctx: Context, catalog: Catalog, cloudId: String,
                localPath: String): SyncPair {
        val canon = File(localPath).canonicalPath
        val list = pairs(ctx)
        list.firstOrNull { it.cloudId == cloudId &&
            File(it.localPath).canonicalPath == canon }?.let { return it }
        for (p in list) {
            val other = File(p.localPath).canonicalPath
            if (canon == other || canon.startsWith(other + "/") ||
                other.startsWith(canon + "/"))
                throw Exception("Esa carpeta del móvil ya se sincroniza " +
                    "con otra carpeta de la nube: ${p.localPath}")
            if (cloudAncestor(catalog, p.cloudId, cloudId) ||
                cloudAncestor(catalog, cloudId, p.cloudId))
                throw Exception("Esa carpeta de la nube ya se sincroniza " +
                    "con ${p.localPath}")
        }
        val pair = SyncPair(cloudId, canon)
        list.add(pair); savePairs(ctx, list)
        return pair
    }
    fun removePair(ctx: Context, pair: SyncPair) {
        savePairs(ctx, pairs(ctx).filter {
            !(it.cloudId == pair.cloudId && it.localPath == pair.localPath) })
    }

    // ---------- utilidades de catálogo ----------
    fun cloudPath(catalog: Catalog, id: String): String {
        if (id == "root") return "Mi nube"
        val parts = mutableListOf<String>()
        var cur = catalog.nodes.find { it.id == id }
        while (cur != null) {
            parts.add(0, cur.name)
            cur = catalog.nodes.find { it.id == cur.parentId }
        }
        return if (parts.isEmpty()) "Mi nube" else "Mi nube / " + parts.joinToString(" / ")
    }
    fun cloudDirs(catalog: Catalog): List<Pair<String, String>> =
        listOf("root" to "Mi nube") + catalog.nodes
            .filter { it.isDir && !it.trashed }
            .map { it.id to cloudPath(catalog, it.id) }
            .sortedBy { it.second.lowercase() }

    private fun refreshInto(ctx: Context, catalog: Catalog,
                            progress: (String) -> Unit) {
        val remote = Service.fetchCatalog(ctx, progress)
        if (remote != null) {
            catalog.revision = remote.revision
            catalog.updatedAt = remote.updatedAt
            catalog.config = remote.config
            catalog.nodes.clear(); catalog.nodes.addAll(remote.nodes)
        } else if (Service.lastCatalogFound) {
            throw Exception(Service.lastCatalogError.ifEmpty {
                "No se pudo leer el wdcat" })
        } else if (Service.primaryChat(ctx) == 0L ||
            Service.password(ctx).isEmpty() || !Td.ready) {
            // Sin wdcat leído de verdad no se copia ni se
            // sincroniza: un catálogo viejo podría propagar
            // borrados que no existen.
            throw Exception(Service.lastCatalogError.ifEmpty {
                "Inicia sesión en Telegram y pon la contraseña en Ajustes" })
        }
    }
    private fun mimeOf(f: File): String =
        MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
    private fun sha256(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered().use { ins ->
            val buf = ByteArray(1024 * 1024)
            while (true) {
                val n = ins.read(buf); if (n < 0) break
                d.update(buf, 0, n)
            }
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }
    private fun child(catalog: Catalog, parentId: String, name: String): Node? =
        catalog.nodes.filter { it.parentId == parentId && !it.trashed &&
            it.name.equals(name, ignoreCase = true) }
            .sortedByDescending { it.modifiedAt }.firstOrNull()
    private fun ensureCloudDir(ctx: Context, catalog: Catalog, parentId: String,
                               name: String): Node {
        child(catalog, parentId, name)?.let {
            if (it.isDir) return it
            throw Exception("Ya hay un archivo llamado «$name» donde va una carpeta")
        }
        val parent = catalog.nodes.find { it.id == parentId }
        val node = Node(UUID.randomUUID().toString(), parentId, name, true)
        node.sourceChatId = parent?.sourceChatId?.takeIf { it != 0L }
            ?: Service.targetChat(ctx)
        catalog.nodes.add(node)
        return node
    }
    private fun ensureCloudPath(ctx: Context, catalog: Catalog, parentId: String,
                                relDir: String): String {
        var cur = parentId
        if (relDir.isEmpty()) return cur
        for (part in relDir.split("/").filter { it.isNotEmpty() })
            cur = ensureCloudDir(ctx, catalog, cur, part).id
        return cur
    }

    private class Publisher(val ctx: Context, val catalog: Catalog,
                            val progress: (String) -> Unit) {
        var pending = 0
        val oldParts = mutableListOf<Node>()
        fun changed() {
            pending++
            if (pending >= 10) publish()
        }
        fun publish() {
            if (pending == 0 && oldParts.isEmpty()) return
            Service.publishCatalog(ctx, catalog, progress)
            pending = 0
            // Los trozos antiguos se borran solo con el wdcat
            // nuevo ya publicado en Telegram.
            oldParts.forEach { Service.deleteParts(it) }
            oldParts.clear()
        }
    }

    // Sube un archivo local; si ya existe en la nube con el
    // mismo contenido lo salta, y si cambió lo sustituye en la
    // misma ficha. Devuelve true si subió.
    private fun uploadLocal(ctx: Context, catalog: Catalog, file: File,
                            parentId: String, existing: Node?,
                            pub: Publisher, progress: (String) -> Unit,
                            forceName: String = file.name): Boolean {
        if (existing != null && !existing.isDir &&
            existing.size == file.length() && existing.sha256 != null &&
            existing.sha256 == sha256(file)) {
            if (existing.modifiedAt != file.lastModified())
                existing.modifiedAt = file.lastModified()
            return false
        }
        val fresh = Service.uploadFile(ctx, file, forceName, mimeOf(file),
            parentId, progress)
        fresh.modifiedAt = file.lastModified()
        if (existing == null) {
            catalog.nodes.add(fresh)
        } else {
            if (existing.parts.isNotEmpty())
                pub.oldParts.add(Node(existing.id, existing.parentId,
                    existing.name, false).apply { parts.addAll(existing.parts) })
            existing.name = forceName
            existing.size = fresh.size
            existing.mimeType = fresh.mimeType
            existing.modifiedAt = fresh.modifiedAt
            existing.chunkMb = fresh.chunkMb
            existing.sha256 = fresh.sha256
            existing.sourceChatId = fresh.sourceChatId
            existing.sourceEncrypted = true
            existing.preview = fresh.preview ?: existing.preview
            existing.parts.clear(); existing.parts.addAll(fresh.parts)
        }
        pub.changed()
        return true
    }
    private fun downloadTo(ctx: Context, node: Node, dest: File,
                           progress: (String) -> Unit) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, ".cloudtel-tmp-" + UUID.randomUUID())
        try {
            Service.download(ctx, node, tmp, progress)
            if (dest.exists() && !dest.delete())
                throw Exception("No se pudo sustituir ${dest.absolutePath}")
            if (!tmp.renameTo(dest)) {
                tmp.inputStream().buffered().use { ins ->
                    dest.outputStream().buffered().use { ins.copyTo(it) } }
                tmp.delete()
            }
            if (node.modifiedAt > 0) dest.setLastModified(node.modifiedAt)
        } finally { tmp.delete() }
    }

    private data class LocalEntry(val rel: String, val file: File, val isDir: Boolean)
    private fun scanLocal(root: File): Map<String, LocalEntry> {
        val out = linkedMapOf<String, LocalEntry>()
        fun walk(dir: File, prefix: String) {
            val kids = dir.listFiles()?.sortedBy { it.name.lowercase() }
                ?: throw Exception("No se puede leer ${dir.absolutePath}")
            for (f in kids) {
                if (Files.isSymbolicLink(f.toPath())) continue
                val rel = if (prefix.isEmpty()) f.name else "$prefix/${f.name}"
                if (f.isDirectory) {
                    out[rel] = LocalEntry(rel, f, true)
                    walk(f, rel)
                } else if (f.isFile) out[rel] = LocalEntry(rel, f, false)
            }
        }
        walk(root, "")
        return out
    }
    private fun scanCloud(catalog: Catalog, rootId: String): Map<String, Node> {
        val out = linkedMapOf<String, Node>()
        fun walk(parentId: String, prefix: String) {
            val kids = catalog.nodes.filter {
                it.parentId == parentId && !it.trashed }
                .sortedBy { it.name.lowercase() }
            for (n in kids) {
                val rel = if (prefix.isEmpty()) n.name else "$prefix/${n.name}"
                val prev = out[rel]
                if (prev == null || n.modifiedAt > prev.modifiedAt) out[rel] = n
                if (n.isDir) walk(n.id, rel)
            }
        }
        walk(rootId, "")
        return out
    }

    // ---------- copiar carpeta local a la nube ----------
    fun copyLocalToCloud(ctx: Context, catalog: Catalog, localDir: File,
                         destParentId: String,
                         progress: (String) -> Unit): String {
        if (!localDir.isDirectory)
            throw Exception("No es una carpeta: ${localDir.absolutePath}")
        refreshInto(ctx, catalog, progress)
        val pub = Publisher(ctx, catalog, progress)
        val destRoot = ensureCloudDir(ctx, catalog, destParentId, localDir.name)
        pub.changed()
        val entries = scanLocal(localDir)
        var uploaded = 0; var skipped = 0; var dirs = 0
        val errors = mutableListOf<String>()
        for ((rel, e) in entries) {
            if (Service.cancelled) throw Exception("Copia cancelada")
            try {
                if (e.isDir) {
                    ensureCloudPath(ctx, catalog, destRoot.id, rel)
                    dirs++; pub.changed()
                } else {
                    val parentRel = rel.substringBeforeLast('/', "")
                    val parentId = ensureCloudPath(ctx, catalog, destRoot.id, parentRel)
                    val existing = child(catalog, parentId, e.file.name)
                    if (existing != null && existing.isDir)
                        throw Exception("Ya hay una carpeta llamada «${e.file.name}»")
                    progress("Copiando $rel…")
                    if (uploadLocal(ctx, catalog, e.file, parentId, existing,
                            pub, progress)) uploaded++ else skipped++
                }
            } catch (ex: Exception) {
                if (ex.message == "Copia cancelada") throw ex
                errors.add("$rel: ${ex.message}")
            }
        }
        pub.publish()
        if (pub.pending > 0 || errors.isEmpty())
            Service.publishCatalog(ctx, catalog, progress)
        return "Copiado a ${cloudPath(catalog, destRoot.id)}: " +
            "$uploaded archivo(s) subido(s), $skipped ya igual(es), " +
            "$dirs carpeta(s)" +
            if (errors.isEmpty()) ", wdcat actualizado"
            else ". Errores (${errors.size}): " +
                errors.take(5).joinToString(" · ")
    }

    // ---------- sincronización bidireccional ----------
    private fun stateEntry(dir: Boolean, size: Long, sha: String?,
                           localMtime: Long, cloudMtime: Long,
                           nodeId: String) = JSONObject()
        .put("dir", dir).put("size", size)
        .put("sha", sha ?: JSONObject.NULL)
        .put("localMtime", localMtime).put("cloudMtime", cloudMtime)
        .put("nodeId", nodeId)

    fun syncPair(ctx: Context, catalog: Catalog, pair: SyncPair,
                 progress: (String) -> Unit): String {
        val root = File(pair.localPath)
        if (!root.isDirectory)
            throw Exception("La carpeta del móvil ya no existe: " +
                "${pair.localPath}. Vuelve a vincularla.")
        refreshInto(ctx, catalog, progress)
        if (pair.cloudId != "root") {
            val cloudRoot = catalog.nodes.find { it.id == pair.cloudId }
            if (cloudRoot == null || !cloudRoot.isDir || cloudRoot.trashed)
                throw Exception("La carpeta de la nube vinculada ya no " +
                    "existe. Vuelve a vincularla.")
        }
        val pub = Publisher(ctx, catalog, progress)
        val prev = pair.state
        var local = scanLocal(root)
        var cloud = scanCloud(catalog, pair.cloudId)
        var uploaded = 0; var downloaded = 0; var deleted = 0
        var conflicts = 0; var unchanged = 0
        val errors = mutableListOf<String>()
        val newState = JSONObject()

        fun prevOf(rel: String): JSONObject? = prev.optJSONObject(rel)
        fun adopt(rel: String, e: LocalEntry?, n: Node?) {
            newState.put(rel, stateEntry(e?.isDir ?: n?.isDir ?: false,
                n?.size ?: e?.file?.length() ?: 0,
                n?.sha256,
                e?.file?.lastModified() ?: 0,
                n?.modifiedAt ?: 0, n?.id ?: ""))
        }
        fun keepPrev(rel: String) {
            prevOf(rel)?.let { newState.put(rel, it) }
        }

        // Carpetas: crear las que falten en el otro lado; si una
        // carpeta sincronizada desapareció de un lado y está
        // vacía en el otro, se propaga el borrado.
        val dirRels = (local.values.filter { it.isDir }.map { it.rel } +
            cloud.values.filter { it.isDir }.map {
                cloud.entries.first { e -> e.value.id == it.id }.key } +
            prev.keys().asSequence().filter {
                prev.optJSONObject(it)?.optBoolean("dir") == true }.toList())
            .toSet().sortedBy { it.count { c -> c == '/' } }
        for (rel in dirRels) {
            try {
                val e = local[rel]; val n = cloud[rel]; val p = prevOf(rel)
                when {
                    e != null && n != null && n.isDir -> adopt(rel, e, n)
                    e != null && n == null && p != null -> {
                        val hasKids = local.keys.any { it.startsWith("$rel/") }
                        if (!hasKids) {
                            if (e.file.delete()) deleted++
                        } else {
                            ensureCloudPath(ctx, catalog, pair.cloudId, rel)
                            pub.changed()
                            adopt(rel, e, scanCloud(catalog, pair.cloudId)[rel])
                        }
                    }
                    e != null && n == null -> {
                        ensureCloudPath(ctx, catalog, pair.cloudId, rel)
                        pub.changed()
                        adopt(rel, e, scanCloud(catalog, pair.cloudId)[rel])
                    }
                    e == null && n != null && n.isDir && p != null -> {
                        val hasKids = cloud.keys.any { it.startsWith("$rel/") }
                        if (!hasKids) {
                            n.trashed = true; deleted++; pub.changed()
                        } else {
                            File(root, rel).mkdirs()
                            adopt(rel, LocalEntry(rel, File(root, rel), true), n)
                        }
                    }
                    e == null && n != null && n.isDir -> {
                        File(root, rel).mkdirs()
                        adopt(rel, LocalEntry(rel, File(root, rel), true), n)
                    }
                    e != null && n != null && !n.isDir ->
                        errors.add("$rel: en la nube es un archivo y en el móvil una carpeta")
                }
            } catch (ex: Exception) {
                errors.add("$rel: ${ex.message}"); keepPrev(rel)
            }
        }
        local = scanLocal(root)
        cloud = scanCloud(catalog, pair.cloudId)

        fun conflictRel(rel: String): String {
            val stamp = SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.US)
                .format(Date())
            val dir = rel.substringBeforeLast('/', "")
            val name = rel.substringAfterLast('/')
            val base = name.substringBeforeLast('.', name)
            val ext = name.substringAfterLast('.', "")
            var candidate = (if (dir.isEmpty()) "" else "$dir/") +
                base + " (conflicto $stamp)" +
                if (ext.isEmpty() || ext == name) "" else ".$ext"
            var i = 2
            while (File(root, candidate).exists() || cloud.containsKey(candidate)) {
                candidate = (if (dir.isEmpty()) "" else "$dir/") +
                    base + " (conflicto $stamp $i)" +
                    if (ext.isEmpty() || ext == name) "" else ".$ext"
                i++
            }
            return candidate
        }

        val fileRels = (local.values.filter { !it.isDir }.map { it.rel } +
            cloud.entries.filter { !it.value.isDir }.map { it.key } +
            prev.keys().asSequence().filter {
                prev.optJSONObject(it)?.optBoolean("dir") != true }.toList())
            .toSet().sorted()
        for (rel in fileRels) {
            if (Service.cancelled) throw Exception("Sincronización cancelada")
            val e = local[rel]?.takeIf { !it.isDir }
            val n = cloud[rel]?.takeIf { !it.isDir }
            val p = prevOf(rel)
            try {
                progress("Sincronizando $rel…")
                val parentRel = rel.substringBeforeLast('/', "")
                fun cloudParentId() =
                    ensureCloudPath(ctx, catalog, pair.cloudId, parentRel)
                when {
                    e != null && n != null -> {
                        val localSha by lazy { sha256(e.file) }
                        val sameContent = e.file.length() == n.size &&
                            n.sha256 != null && n.sha256 == localSha
                        if (sameContent) {
                            unchanged++; adopt(rel, e, n)
                        } else if (p == null) {
                            // Primera sincronización con versiones
                            // distintas: gana la más reciente y la
                            // otra se conserva como conflicto.
                            conflicts++
                            val crel = conflictRel(rel)
                            if (e.file.lastModified() >= n.modifiedAt) {
                                val cfile = File(root, crel)
                                downloadTo(ctx, n, cfile, progress)
                                val cnodeParent = cloudParentId()
                                uploadLocal(ctx, catalog, cfile, cnodeParent,
                                    null, pub, progress, cfile.name)
                                downloaded++
                                if (uploadLocal(ctx, catalog, e.file,
                                        cloudParentId(), n, pub, progress))
                                    uploaded++
                            } else {
                                val cfile = File(root, crel)
                                cfile.parentFile?.mkdirs()
                                e.file.copyTo(cfile, overwrite = false)
                                cfile.setLastModified(e.file.lastModified())
                                uploadLocal(ctx, catalog, cfile,
                                    cloudParentId(), null, pub, progress,
                                    cfile.name)
                                uploaded++
                                downloadTo(ctx, n, e.file, progress)
                                downloaded++
                            }
                            adopt(rel, LocalEntry(rel, e.file, false),
                                scanCloud(catalog, pair.cloudId)[rel] ?: n)
                            val cEntry = LocalEntry(crel, File(root, crel), false)
                            adopt(crel, cEntry,
                                scanCloud(catalog, pair.cloudId)[crel])
                        } else {
                            val localChanged = e.file.length() != p.optLong("size") ||
                                (kotlin.math.abs(e.file.lastModified() -
                                    p.optLong("localMtime")) > 2000 &&
                                    (p.strOrNull("sha") == null ||
                                        localSha != p.strOrNull("sha")))
                            val cloudChanged = n.size != p.optLong("size") ||
                                (n.sha256 != null && p.strOrNull("sha") != null &&
                                    n.sha256 != p.strOrNull("sha")) ||
                                (n.sha256 == null &&
                                    kotlin.math.abs(n.modifiedAt -
                                        p.optLong("cloudMtime")) > 2000)
                            when {
                                !localChanged && !cloudChanged -> {
                                    unchanged++; adopt(rel, e, n)
                                }
                                localChanged && !cloudChanged -> {
                                    if (uploadLocal(ctx, catalog, e.file,
                                            cloudParentId(), n, pub, progress))
                                        uploaded++ else unchanged++
                                    adopt(rel, e, n)
                                }
                                !localChanged && cloudChanged -> {
                                    downloadTo(ctx, n, e.file, progress)
                                    downloaded++; adopt(rel, e, n)
                                }
                                else -> {
                                    conflicts++
                                    val crel = conflictRel(rel)
                                    if (e.file.lastModified() >= n.modifiedAt) {
                                        val cfile = File(root, crel)
                                        downloadTo(ctx, n, cfile, progress)
                                        uploadLocal(ctx, catalog, cfile,
                                            cloudParentId(), null, pub,
                                            progress, cfile.name)
                                        downloaded++
                                        if (uploadLocal(ctx, catalog, e.file,
                                                cloudParentId(), n, pub,
                                                progress)) uploaded++
                                    } else {
                                        val cfile = File(root, crel)
                                        cfile.parentFile?.mkdirs()
                                        e.file.copyTo(cfile, overwrite = false)
                                        cfile.setLastModified(e.file.lastModified())
                                        uploadLocal(ctx, catalog, cfile,
                                            cloudParentId(), null, pub,
                                            progress, cfile.name)
                                        uploaded++
                                        downloadTo(ctx, n, e.file, progress)
                                        downloaded++
                                    }
                                    adopt(rel, LocalEntry(rel, e.file, false), n)
                                    adopt(crel,
                                        LocalEntry(crel, File(root, crel), false),
                                        scanCloud(catalog, pair.cloudId)[crel])
                                }
                            }
                        }
                    }
                    e != null && n == null -> {
                        if (p != null) {
                            // Borrado en la nube: si el local no
                            // cambió se propaga; si cambió, se
                            // vuelve a subir.
                            val changed = e.file.length() != p.optLong("size") ||
                                (kotlin.math.abs(e.file.lastModified() -
                                    p.optLong("localMtime")) > 2000 &&
                                    (p.strOrNull("sha") == null ||
                                        sha256(e.file) != p.strOrNull("sha")))
                            if (!changed) {
                                if (e.file.delete()) deleted++
                            } else {
                                val parentId = cloudParentId()
                                uploadLocal(ctx, catalog, e.file, parentId,
                                    null, pub, progress)
                                uploaded++
                                adopt(rel, e,
                                    scanCloud(catalog, pair.cloudId)[rel])
                            }
                        } else {
                            val parentId = cloudParentId()
                            if (uploadLocal(ctx, catalog, e.file, parentId,
                                    null, pub, progress)) uploaded++
                            adopt(rel, e, scanCloud(catalog, pair.cloudId)[rel])
                        }
                    }
                    e == null && n != null -> {
                        if (p != null) {
                            // Borrado en el móvil: si la nube no
                            // cambió va a la papelera; si cambió,
                            // se descarga de vuelta.
                            val changed = n.size != p.optLong("size") ||
                                (n.sha256 != null && p.strOrNull("sha") != null &&
                                    n.sha256 != p.strOrNull("sha"))
                            if (!changed) {
                                n.trashed = true; deleted++; pub.changed()
                            } else {
                                val dest = File(root, rel)
                                downloadTo(ctx, n, dest, progress)
                                downloaded++
                                adopt(rel, LocalEntry(rel, dest, false), n)
                            }
                        } else {
                            val dest = File(root, rel)
                            downloadTo(ctx, n, dest, progress)
                            downloaded++
                            adopt(rel, LocalEntry(rel, dest, false), n)
                        }
                    }
                    else -> { /* borrado en ambos lados */ }
                }
            } catch (ex: Exception) {
                if (ex.message == "Sincronización cancelada") throw ex
                errors.add("$rel: ${ex.message}")
                keepPrev(rel)
            }
            cloud = scanCloud(catalog, pair.cloudId)
        }
        pub.publish()
        Service.publishCatalog(ctx, catalog, progress)
        pair.state = newState
        pair.lastSync = System.currentTimeMillis()
        val list = pairs(ctx).map {
            if (it.cloudId == pair.cloudId && it.localPath == pair.localPath)
                pair else it }
        savePairs(ctx, list)
        return "Sincronizado ⇄ ${root.name}: $uploaded subido(s), " +
            "$downloaded bajado(s), $deleted borrado(s), " +
            "$conflicts conflicto(s) conservado(s), $unchanged sin cambios" +
            if (errors.isEmpty()) ", wdcat actualizado"
            else ". Errores (${errors.size}): " +
                errors.take(5).joinToString(" · ")
    }
}

// ---------- selectores ----------
@Composable
fun CloudFolderPickerDialog(catalog: Catalog, title: String,
                            onDismiss: () -> Unit,
                            onPick: (String) -> Unit) {
    val dirs = remember(catalog) { FolderSync.cloudDirs(catalog) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(dirs, key = { it.first }) { (id, path) ->
                    TextButton(onClick = { onPick(id) },
                        modifier = Modifier.fillMaxWidth()) {
                        Text("📁 $path", modifier = Modifier.weight(1f),
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } })
}

@Composable
fun LocalFolderPickerDialog(title: String, onDismiss: () -> Unit,
                            onPick: (File) -> Unit) {
    val root = Environment.getExternalStorageDirectory()
    val hasAccess = android.os.Build.VERSION.SDK_INT < 30 ||
        Environment.isExternalStorageManager()
    var path by remember { mutableStateOf(root) }
    val dirs = remember(path) {
        (path.listFiles()?.filter { it.isDirectory &&
            !Files.isSymbolicLink(it.toPath()) } ?: emptyList())
            .sortedBy { it.name.lowercase() }
    }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                if (!hasAccess) Text("Da primero permiso de acceso a " +
                    "todos los archivos en Almacenamiento interno.")
                Text(path.absolutePath, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                if (path.absolutePath != root.absolutePath)
                    TextButton(onClick = { path.parentFile?.let { path = it } }) {
                        Text("↑ Carpeta superior") }
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(dirs, key = { it.absolutePath }) { f ->
                        Row(Modifier.fillMaxWidth()
                            .clickable { path = f }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("📁 ${f.name}", modifier = Modifier.weight(1f),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.width(8.dp))
                            Text("›")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(path) }, enabled = hasAccess) {
                Text("Usar esta carpeta") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } })
}
