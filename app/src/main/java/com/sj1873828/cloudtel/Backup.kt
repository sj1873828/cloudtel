package com.sj1873828.cloudtel

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException

// Copia completa cloudtel (`.cloudtel`), mismo contenedor que
// mediatel: zip cifrado entero con WDF1 (AES-256-GCM +
// PBKDF2-HMAC-SHA256 120.000 iteraciones, AAD
// "wdFotos-telegram-v1") con meta.json {app:"cloudtel",
// kind:"full-backup", version:1, appVersion, prefs, secure},
// cloudtel_catalog.json (estructura de carpetas/archivos, el
// mismo JSON del wdcat) y tdlib/** (sesión TDLib).
// No es importable en mediatel ni una copia .mediatel se importa
// aquí: el contenedor y el cifrado son los mismos, pero los
// datos (catálogo de carpetas frente a histórico multimedia)
// son distintos y cada app rechaza la copia de la otra.
// Autor: Ángel
object CloudtelBackup {

    data class ExportResult(val channels: Int, val dirs: Int, val files: Int)
    data class ImportResult(val channels: Int, val dirs: Int, val files: Int,
                            val hasSession: Boolean)

    private fun selectedChats(context: Context, selected: Set<Long>?): List<TgChat> {
        val all = Store.chats(context)
        return if (selected == null) all else all.filter { it.chatId in selected }
    }

    // Nodos que viajan: todas las carpetas (la estructura) y los
    // archivos cuyos trozos están en los canales marcados (o sin
    // trozos). Con selección, un archivo repartido en un canal
    // desmarcado no viaja.
    private fun exportNodes(context: Context, selected: Set<Long>?): List<Node> {
        val cat = Store.loadCatalog(context)
        if (selected == null) return cat.nodes
        return cat.nodes.filter { n ->
            n.isDir || n.parts.isEmpty() ||
                n.parts.all { it.chatId in selected }
        }
    }

    // Exporta en streaming: zip cifrado WDF1 trozo a trozo, sin
    // cargar la copia entera en memoria (la sesión TDLib pesa).
    fun exportToFile(context: Context, password: String,
                     selected: Set<Long>?, output: File): ExportResult {
        require(password.isNotEmpty()) { "Escribe una contraseña para la copia" }
        val wasStarted = Td.started
        if (wasStarted && !Td.close())
            throw Exception("Telegram no terminó de cerrar su sesión: " +
                "espera unos segundos y repite la exportación, para " +
                "que la copia no salga incompleta")
        try {
            output.parentFile?.mkdirs()
            BufferedOutputStream(output.outputStream()).use { raw ->
                Crypto.Encrypt1OutputStream(raw, password).use { encrypted ->
                    ZipOutputStream(BufferedOutputStream(encrypted)).use { zip ->
                        zip.putNextEntry(ZipEntry("meta.json"))
                        zip.write(collectMeta(context, selected)
                            .toString().toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                        zip.putNextEntry(ZipEntry("cloudtel_catalog.json"))
                        val nodes = exportNodes(context, selected)
                        val cat = Store.loadCatalog(context)
                        Catalog(cat.revision, cat.updatedAt,
                            nodes.toMutableList()).writeJson(zip)
                        zip.closeEntry()
                        val tdlibDir = File(context.filesDir, "tdlib")
                        if (tdlibDir.exists()) {
                            tdlibDir.walkTopDown().filter { it.isFile }
                                .sortedBy { it.path }.forEach { file ->
                                    val rel = file.relativeTo(tdlibDir).path
                                    zip.putNextEntry(ZipEntry("tdlib/$rel"))
                                    file.inputStream().use { it.copyTo(zip) }
                                    zip.closeEntry()
                                }
                        }
                    }
                }
            }
            if (output.length() <= 32)
                throw Exception("La copia exportada quedó vacía")
            return output.inputStream().use {
                verifyExportStream(context, it, password, selected) }
        } finally {
            if (wasStarted && Store.secret(context, "api_id").isNotEmpty())
                Td.start(context)
        }
    }

    private fun collectMeta(context: Context, selected: Set<Long>?): JSONObject {
        val chats = selectedChats(context, selected)
        val prefMap = JSONObject()
        fun putPref(key: String, value: Any) {
            val item = JSONObject()
            when (value) {
                is String -> item.put("t", "s").put("v", value)
                is Boolean -> item.put("t", "b").put("v", value)
                is Int -> item.put("t", "i").put("v", value)
                is Long -> item.put("t", "i").put("v", value)
                else -> return
            }
            prefMap.put(key, item)
        }
        putPref("cloudtel_chats", JSONArray().apply {
            chats.forEach {
                put(JSONObject().put("chatId", it.chatId).put("title", it.title))
            }
        }.toString())
        putPref("cloudtel_primary_chat",
            if (chats.any { it.chatId == Service.primaryChat(context) })
                Service.primaryChat(context) else chats.firstOrNull()?.chatId ?: 0L)
        putPref("cloudtel_target_chat", Store.getLong(context, "target_chat", 0))
        putPref("cloudtel_chunk_mb", Service.chunkMb(context))
        putPref("cloudtel_rotation", Store.getBool(context, "rotation", false))
        putPref("cloudtel_rotation_idx", Store.getInt(context, "rotation_idx", 0))

        val secure = JSONObject()
        for ((key, storeKey) in listOf(
            "telegram_api_id" to "api_id",
            "telegram_api_hash" to "api_hash",
            "telegram_phone" to "phone",
            "encryption_password_secure" to "encryption_password")) {
            val value = Store.secret(context, storeKey)
            if (value.isNotEmpty()) secure.put(key, value)
        }
        return JSONObject()
            .put("app", "cloudtel")
            .put("kind", "full-backup")
            .put("version", 1)
            .put("appVersion", "cloudtel-1.0.1")
            .put("prefs", prefMap)
            .put("secure", secure)
    }

    // Verificación real de la copia recién exportada, en
    // streaming: descifra con su contraseña (la etiqueta GCM se
    // comprueba al final), lee el zip entrada a entrada y
    // comprueba que van los canales marcados y su catálogo.
    fun verifyExportStream(context: Context, data: InputStream,
                           password: String,
                           selected: Set<Long>? = null): ExportResult {
        var meta: JSONObject? = null
        var catalog: Catalog? = null
        Crypto.Decrypt1InputStream(BufferedInputStream(data), password).use { plain ->
            ZipInputStream(plain).use { input ->
                var entry = input.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        when (entry.name) {
                            "meta.json" -> meta = JSONObject(
                                String(input.readBytes(), Charsets.UTF_8))
                            "cloudtel_catalog.json" -> catalog = Catalog.parse(
                                String(input.readBytes(), Charsets.UTF_8))
                            else -> skipFully(input)
                        }
                    }
                    entry = input.nextEntry
                }
            }
        }
        val metaJson = meta ?: throw Exception("La copia exportada no lleva meta.json")
        val cat = catalog
            ?: throw Exception("La copia exportada no lleva el catálogo")
        val wanted = selectedChats(context, selected).map { it.chatId }
        val insideText = metaJson.optJSONObject("prefs")
            ?.optJSONObject("cloudtel_chats")?.optString("v") ?: "[]"
        val insideArray = JSONArray(insideText)
        val inside = (0 until insideArray.length())
            .map { insideArray.getJSONObject(it).getLong("chatId") }
        if (inside != wanted)
            throw Exception("La copia exportada no lleva los canales marcados")
        if (selected != null && cat.nodes.any { n ->
                !n.isDir && n.parts.any { it.chatId !in selected } })
            throw Exception("La copia exportada lleva archivos de un canal desmarcado")
        return ExportResult(inside.size,
            cat.nodes.count { it.isDir }, cat.nodes.count { !it.isDir })
    }

    private fun skipFully(input: InputStream) {
        val buf = ByteArray(64 * 1024)
        while (input.read(buf) >= 0) { }
    }

    // Importa en streaming validando primero: descifra a un
    // temporal (la etiqueta GCM se comprueba entera), lee y
    // valida meta y catálogo, y solo entonces aplica. Si la
    // contraseña no es o el archivo no es una copia cloudtel,
    // no se toca nada de la instalación actual.
    fun importFromStream(context: Context, data: InputStream,
                         password: String): ImportResult {
        require(password.isNotEmpty()) { "Escribe la contraseña de la copia" }
        val tmp = File(context.cacheDir, "import-cloudtel.zip")
        try {
            val head = ByteArray(4)
            val buffered = BufferedInputStream(data)
            buffered.mark(8)
            var read = 0
            while (read < 4) {
                val n = buffered.read(head, read, 4 - read)
                if (n < 0) break; read += n
            }
            buffered.reset()
            if (!Crypto.isWdf1(head))
                throw Exception("El archivo no es una copia cifrada cloudtel " +
                    "(falta la cabecera WDF1)")
            try {
                Crypto.Decrypt1InputStream(buffered, password).use { plain ->
                    BufferedOutputStream(tmp.outputStream()).use { out ->
                        plain.copyTo(out)
                    }
                }
            } catch (e: AEADBadTagException) {
                throw Exception("Contraseña de la copia incorrecta: " +
                    "no se ha importado nada")
            }
            var meta: JSONObject? = null
            var catalog: Catalog? = null
            var hasSession = false
            try {
                ZipInputStream(BufferedInputStream(tmp.inputStream())).use { input ->
                    var entry = input.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            when {
                                entry.name == "meta.json" -> meta = JSONObject(
                                    String(input.readBytes(), Charsets.UTF_8))
                                entry.name == "cloudtel_catalog.json" ->
                                    catalog = Catalog.parse(
                                        String(input.readBytes(), Charsets.UTF_8))
                                entry.name.startsWith("tdlib/") -> {
                                    hasSession = true; skipFully(input)
                                }
                                else -> skipFully(input)
                            }
                        }
                        entry = input.nextEntry
                    }
                }
            } catch (e: Exception) {
                throw Exception("Copia dañada o no reconocida: ${e.message}")
            }
            val metaJson = meta
                ?: throw Exception("Copia no reconocida: falta meta.json")
            if (metaJson.optString("app") != "cloudtel")
                throw Exception("Copia no reconocida: no es de cloudtel " +
                    "(una copia .mediatel no se importa aquí)")
            val imported = catalog
                ?: throw Exception("Copia no reconocida: falta el catálogo")

            Td.close()
            try {
                if (hasSession) restoreSession(context, tmp)
                applyMeta(context, metaJson)
                val merged = mergeCatalog(context, imported)
                Store.saveCatalog(context, merged)
                return ImportResult(Store.chats(context).size,
                    merged.nodes.count { it.isDir },
                    merged.nodes.count { !it.isDir }, hasSession)
            } finally {
                if (Store.secret(context, "api_id").isNotEmpty())
                    Td.start(context)
            }
        } finally {
            tmp.delete()
        }
    }

    private fun restoreSession(context: Context, zipFile: File) {
        val tdlibDir = File(context.filesDir, "tdlib")
        val staging = File(context.cacheDir, "import-tdlib")
        staging.deleteRecursively(); staging.mkdirs()
        val base = staging.canonicalPath
        ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { input ->
            var entry = input.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.startsWith("tdlib/")) {
                    val target = File(staging, entry.name.substring(6))
                    if (target.canonicalPath.startsWith(base)) {
                        target.parentFile?.mkdirs()
                        BufferedOutputStream(target.outputStream()).use { out ->
                            input.copyTo(out)
                        }
                    } else skipFully(input)
                } else if (!entry.isDirectory) skipFully(input)
                entry = input.nextEntry
            }
        }
        tdlibDir.deleteRecursively()
        if (!staging.renameTo(tdlibDir)) {
            tdlibDir.mkdirs()
            staging.walkTopDown().filter { it.isFile }.forEach { file ->
                val target = File(tdlibDir, file.relativeTo(staging).path)
                target.parentFile?.mkdirs()
                file.inputStream().use { i ->
                    BufferedOutputStream(target.outputStream()).use { o ->
                        i.copyTo(o)
                    }
                }
            }
            staging.deleteRecursively()
        }
    }

    private fun applyMeta(context: Context, meta: JSONObject) {
        val prefMap = meta.optJSONObject("prefs")
        if (prefMap != null) {
            for (key in prefMap.keys()) {
                val item = prefMap.optJSONObject(key) ?: continue
                val value = item.opt("v")
                when (key) {
                    "cloudtel_chats" -> {
                        val text = value?.toString() ?: ""
                        if (text.isNotEmpty()) {
                            val a = JSONArray(text)
                            val list = mutableListOf<TgChat>()
                            for (i in 0 until a.length()) {
                                val o = a.getJSONObject(i)
                                list.add(TgChat(o.getLong("chatId"),
                                    o.optString("title")))
                            }
                            if (list.isNotEmpty()) Store.saveChats(context, list)
                        }
                    }
                    "cloudtel_primary_chat" ->
                        Store.putLong(context, "primary_chat",
                            (value as? Number)?.toLong() ?: 0L)
                    "cloudtel_target_chat" ->
                        Store.putLong(context, "target_chat",
                            (value as? Number)?.toLong() ?: 0L)
                    "cloudtel_chunk_mb" ->
                        Store.putInt(context, "chunk_mb",
                            ((value as? Number)?.toInt() ?: 75).coerceIn(1, 1900))
                    "cloudtel_rotation" ->
                        Store.putBool(context, "rotation", value == true)
                    "cloudtel_rotation_idx" ->
                        Store.putInt(context, "rotation_idx",
                            (value as? Number)?.toInt() ?: 0)
                }
            }
        }
        val secure = meta.optJSONObject("secure")
        if (secure != null) {
            for ((key, storeKey) in listOf(
                "telegram_api_id" to "api_id",
                "telegram_api_hash" to "api_hash",
                "telegram_phone" to "phone",
                "encryption_password_secure" to "encryption_password")) {
                val value = secure.optString(key)
                if (value.isNotEmpty()) Store.putSecret(context, storeKey, value)
            }
        }
    }

    // Fusión por id: gana el nodo modificado más tarde, sin
    // perder lo que ya hubiera en local y no venga en la copia.
    private fun mergeCatalog(context: Context, imported: Catalog): Catalog {
        val local = Store.loadCatalog(context)
        val byId = LinkedHashMap<String, Node>()
        for (n in local.nodes) byId[n.id] = n
        for (n in imported.nodes) {
            val cur = byId[n.id]
            if (cur == null || n.modifiedAt >= cur.modifiedAt) byId[n.id] = n
        }
        return Catalog(
            maxOf(local.revision, imported.revision),
            imported.updatedAt.ifEmpty { local.updatedAt },
            byId.values.toMutableList())
    }
}
