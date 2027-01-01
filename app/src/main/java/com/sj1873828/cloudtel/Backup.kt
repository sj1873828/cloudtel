package com.sj1873828.cloudtel

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException

// Copia completa compatible cloudtel / mediatel / wdfotos
// (`.cloudtel`, `.mediatel`, `.wdfotos`): zip cifrado entero
// WDF1 con meta.json {app:"wdFotos", kind:"full-backup"},
// cloudtel_catalog.json (carpetas/archivos cloudtel),
// wdfotos_telegram.json (histórico mediatel/wdfotos generado
// desde el catálogo) y tdlib/** (sesión). Al importar una
// copia mediatel/wdfotos, cada canal pasa a almacenamiento y
// a carpeta con sus archivos; todo dato sin equivalente se
// conserva en Node.extra y en las claves originales (prefs
// pho_prefs y secretos raw_) para reexportar sin perder nada.
// Autor: Ángel
object CloudtelBackup {

    data class ExportResult(val channels: Int, val dirs: Int, val files: Int)
    data class ImportResult(val channels: Int, val dirs: Int, val files: Int,
                            val hasSession: Boolean, val wdcatError: String = "",
                            val phoneImported: Boolean = false,
                            val passwordImported: Boolean = false,
                            val apiImported: Boolean = false)

    // Versión real del paquete instalado (versionName), nunca
    // un texto fijo: así Ajustes y la copia dicen la verdad.
    fun appVersion(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0)
            .versionName ?: "?"
    } catch (e: Exception) { "?" }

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
                        zip.putNextEntry(ZipEntry("wdfotos_telegram.json"))
                        writeHistory(zip, context, nodes)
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
                is Float -> item.put("t", "d").put("v", value.toDouble())
                is Set<*> -> item.put("t", "l")
                    .put("v", JSONArray(value.map { it.toString() }))
                else -> return
            }
            prefMap.put(key, item)
        }
        putPref("cloudtel_chats", JSONArray().apply {
            chats.forEach {
                put(JSONObject().put("chatId", it.chatId).put("title", it.title)
                    .put("kind", it.kind).put("customName", it.customName)
                    .put("typeFilter", it.typeFilter).put("maxSync", it.maxSync))
            }
        }.toString())
        putPref("cloudtel_primary_chat",
            if (chats.any { it.chatId == Service.primaryChat(context) })
                Service.primaryChat(context) else chats.firstOrNull()?.chatId ?: 0L)
        putPref("cloudtel_target_chat", Store.getLong(context, "target_chat", 0))
        putPref("cloudtel_chunk_mb", Service.chunkMb(context))
        putPref("cloudtel_rotation", Store.getBool(context, "rotation", false))
        putPref("cloudtel_rotation_idx", Store.getInt(context, "rotation_idx", 0))
        // Compatibilidad mediatel/wdfotos: canales, destino y ajustes.
        val rawPrefs = context.getSharedPreferences("pho_prefs", Context.MODE_PRIVATE)
        for ((key, value) in rawPrefs.all) {
            if (value is String && value.length > 200_000) continue
            if (value != null && !prefMap.has(key)) putPref(key, value)
        }
        putPref("mediatel_channels", JSONArray().apply {
            chats.forEach {
                put(JSONObject().put("chatId", it.chatId).put("title", it.title)
                    .put("customName", it.customName).put("typeFilter", it.typeFilter)
                    .put("maxSync", it.maxSync).put("kind", it.kind))
            }
        }.toString())
        putPref("wd_telegram_target_chat_id",
            (chats.firstOrNull()?.chatId ?: 0L).toString())
        putPref("wd_telegram_target_chat_title", chats.firstOrNull()?.title ?: "")
        putPref("wd_telegram_encrypt", true)
        putPref("mediatel_chunk_mb", Service.chunkMb(context))
        putPref("mediatel_webdav_url", Store.get(context, "webdav_url"))
        putPref("mediatel_webdav_user", Store.get(context, "webdav_user"))
        putPref("wd_telegram_webdav_url", Store.get(context, "webdav_url"))
        putPref("wd_telegram_webdav_user", Store.get(context, "webdav_user"))

        val secure = JSONObject()
        for (key in Store.rawSecretKeys(context)) {
            if (key.startsWith("mediatel_channel_password_") ||
                key.startsWith("mediatel_channel_access_")) continue
            val v = Store.secret(context, "raw_$key")
            if (v.isNotEmpty()) secure.put(key, v)
        }
        for (ch in chats) {
            val v = Store.channelPassword(context, ch.chatId)
            if (v.isNotEmpty()) secure.put("mediatel_channel_password_${ch.chatId}", v)
            val a = Store.secret(context, "channel_access_${ch.chatId}")
            if (a.isNotEmpty()) secure.put("mediatel_channel_access_${ch.chatId}", a)
            val v2 = Store.secret(context, "channel_password_2_${ch.chatId}")
            if (v2.isNotEmpty())
                secure.put("mediatel_channel_password2_${ch.chatId}", v2)
        }
        val webdavPass = Store.secret(context, "webdav_password")
        if (webdavPass.isNotEmpty()) {
            secure.put("mediatel_webdav_password", webdavPass)
            secure.put("telegram_webdav_password", webdavPass)
        }
        val botToken = Store.secret(context, "bot_token")
        if (botToken.isNotEmpty()) secure.put("telegram_bot_token", botToken)
        val botChat = Store.get(context, "bot_chat_id")
        if (botChat.isNotEmpty()) secure.put("telegram_chat_id", botChat)
        for ((key, storeKey) in listOf(
            "telegram_api_id" to "api_id",
            "telegram_api_hash" to "api_hash",
            "telegram_phone" to "phone",
            "encryption_password_secure" to "encryption_password",
            "encryption_password_2_secure" to "encryption_password_2")) {
            val value = Store.secret(context, storeKey)
            if (value.isNotEmpty()) secure.put(key, value)
        }
        return JSONObject()
            .put("app", "wdFotos")
            .put("kind", "full-backup")
            .put("version", 1)
            .put("appVersion", "cloudtel-" + appVersion(context))
            .put("prefs", prefMap)
            .put("secure", secure)
    }

    private fun historyEntry(context: Context, n: Node): JSONObject? {
        val chatId = n.sourceChatId.takeIf { it != 0L }
            ?: n.parts.firstOrNull()?.chatId?.takeIf { it != 0L } ?: return null
        val o = try { n.extra?.let { JSONObject(it) } ?: JSONObject() }
            catch (e: Exception) { JSONObject() }
        val chat = Store.chats(context).firstOrNull { it.chatId == chatId }
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
        o.put("key", n.id); o.put("localId", n.id); o.put("name", n.name)
        o.put("date", fmt.format(java.util.Date(n.modifiedAt)))
        o.put("uploadedAt", fmt.format(java.util.Date(n.modifiedAt)))
        o.put("encrypted", n.sourceEncrypted); o.put("size", n.size)
        o.put("mimeType", n.mimeType ?: JSONObject.NULL)
        o.put("chatId", chatId); o.put("chatTitle", chat?.title ?: "")
        o.put("remoteName", n.parts.firstOrNull()?.remoteName ?: JSONObject.NULL)
        o.put("format", n.parts.firstOrNull()?.format ?: JSONObject.NULL)
        o.put("parts", JSONArray().apply { n.parts.forEach { put(it.json()) } })
        o.put("partSizeMb", n.chunkMb); o.put("favorite", n.favorite)
        if (!o.has("playlists")) o.put("playlists", JSONArray())
        if (!o.has("tags")) o.put("tags", "")
        if (!o.has("userText")) o.put("userText", "")
        o.put("cloudtelParentId", n.parentId); o.put("cloudtelSha256", n.sha256 ?: JSONObject.NULL)
        o.put("cloudtelTrashed", n.trashed)
        return o
    }
    private fun writeHistory(out: OutputStream, context: Context, nodes: List<Node>) {
        fun w(t: String) { out.write(t.toByteArray(Charsets.UTF_8)) }
        w("{\"app\":\"wdFotos\",\"kind\":\"telegram-history\",\"version\":1,\"entries\":[")
        var first = true
        for (n in nodes) {
            if (n.isDir) continue
            val e = historyEntry(context, n) ?: continue
            if (!first) w(","); first = false; w(e.toString())
        }
        w("]}")
    }
    private fun readValue(r: JsonReader): Any? = when (r.peek()) {
        JsonToken.BEGIN_OBJECT -> JSONObject().apply {
            r.beginObject(); while (r.hasNext()) put(r.nextName(), readValue(r) ?: JSONObject.NULL); r.endObject() }
        JsonToken.BEGIN_ARRAY -> JSONArray().apply {
            r.beginArray(); while (r.hasNext()) put(readValue(r) ?: JSONObject.NULL); r.endArray() }
        JsonToken.STRING -> r.nextString()
        JsonToken.NUMBER -> { val t = r.nextString(); t.toLongOrNull() ?: t.toDoubleOrNull() ?: 0L }
        JsonToken.BOOLEAN -> r.nextBoolean()
        else -> { r.skipValue(); null }
    }
    // Histórico mediatel/wdfotos en streaming, ficha a ficha.
    private fun readHistory(input: InputStream): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val r = JsonReader(input.reader(Charsets.UTF_8))
        r.beginObject()
        while (r.hasNext()) {
            if (r.nextName() == "entries" && r.peek() == JsonToken.BEGIN_ARRAY) {
                r.beginArray()
                while (r.hasNext()) (readValue(r) as? JSONObject)?.let { out.add(it) }
                r.endArray()
            } else r.skipValue()
        }
        r.endObject(); return out
    }
    private fun parseDate(t: String): Long {
        for (f in listOf("yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd")) {
            try { return SimpleDateFormat(f, Locale.US).parse(t.take(19))?.time ?: 0 }
            catch (e: Exception) { }
        }
        return t.toLongOrNull() ?: 0
    }
    // Cada canal del histórico = carpeta; cada ficha = archivo
    // descargable con sus trozos. Todo lo demás queda en extra.
    private fun historyToNodes(entries: List<JSONObject>,
                               names: Map<Long, String>): Pair<List<Node>, List<TgChat>> {
        val nodes = mutableListOf<Node>(); val chats = LinkedHashMap<Long, TgChat>()
        val folders = HashSet<Long>()
        for (o in entries) {
            val chatId = if (o.isNull("chatId")) 0L else o.optLong("chatId")
            if (chatId == 0L) continue
            val title = o.str("chatTitle").ifEmpty { names[chatId] ?: "Canal $chatId" }
            chats.putIfAbsent(chatId, TgChat(chatId, title))
            if (folders.add(chatId)) nodes.add(Node("mediatel-$chatId", "root",
                names[chatId] ?: title, true, sourceChatId = chatId,
                extra = JSONObject().put("mediatelChannel", chatId).toString()))
            val name = o.str("name").ifEmpty { o.str("title") }.ifEmpty { "Archivo" }
            val whenMs = parseDate(o.str("uploadedAt").ifEmpty { o.str("date") })
                .takeIf { it > 0 } ?: System.currentTimeMillis()
            val node = Node(
                o.str("key").ifEmpty { o.str("localId") }
                    .ifEmpty { "hist-$chatId-${o.optLong("originalMessageId")}" },
                "mediatel-$chatId", name, false, size = o.optLong("size"),
                mimeType = o.strOrNull("mimeType"), createdAt = whenMs, modifiedAt = whenMs,
                favorite = o.optBoolean("favorite"),
                chunkMb = if (o.isNull("partSizeMb")) 75 else o.optInt("partSizeMb", 75),
                sha256 = o.strOrNull("cloudtelSha256"),
                sourceChatId = chatId, sourceEncrypted = o.optBoolean("encrypted"),
                extra = o.toString())
            val parts = o.optJSONArray("parts")
            if (parts != null) for (j in 0 until parts.length()) {
                val po = parts.getJSONObject(j)
                val part = Part.from(po)
                node.parts.add(if (part.chatId == 0L) part.copy(chatId = chatId, index = j)
                    else part.copy(index = if (po.has("index")) part.index else j))
            }
            if (node.parts.isEmpty() && o.optLong("originalMessageId") != 0L)
                node.parts.add(Part(0, chatId, MsgId.td(o.optLong("originalMessageId")),
                    o.strOrNull("originalFileId"), o.strOrNull("originalFileUniqueId"),
                    o.strOrNull("remoteName"), o.optLong("size"), 0, o.strOrNull("format")))
            nodes.add(node)
        }
        return nodes to chats.values.toList()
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
        var historyChats = setOf<Long>()
        Crypto.Decrypt1InputStream(BufferedInputStream(data), password).use { plain ->
            ZipInputStream(plain).use { input ->
                var entry = input.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        when (entry.name) {
                            "meta.json" -> meta = JSONObject(
                                String(readCapped(input, 16 * 1024 * 1024),
                                    Charsets.UTF_8))
                            "cloudtel_catalog.json" -> catalog = Catalog.parse(
                                String(readCapped(input, 64 * 1024 * 1024),
                                    Charsets.UTF_8))
                            "wdfotos_telegram.json", "mediatel_telegram.json" ->
                                historyChats = readHistoryIndex(input).second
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
        if (selected != null && historyChats.any { it != 0L && it !in selected })
            throw Exception("La copia exportada lleva histórico de un canal desmarcado")
        return ExportResult(inside.size,
            cat.nodes.count { it.isDir }, cat.nodes.count { !it.isDir })
    }

    private fun skipFully(input: InputStream): Long {
        val buf = ByteArray(64 * 1024); var total = 0L
        while (true) { val n = input.read(buf); if (n < 0) break; total += n }
        return total
    }
    // Lectura con tope (meta.json): una copia con la meta
    // gigante no debe tumbar la app por memoria.
    private fun readCapped(input: InputStream, cap: Int): ByteArray {
        val out = ByteArrayOutputStream(); val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf); if (n < 0) break
            if (out.size() + n > cap)
                throw Exception("meta.json demasiado grande en la copia")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
    // Nombre de entrada normalizado: sin ./ ni / inicial y con
    // barras normales, como escriben mediatel/wdfotos/cloudtel.
    private fun entryName(raw: String): String =
        raw.replace('\\', '/').trimStart('/').removePrefix("./")
    // Cuenta fichas e ids de canal del histórico en streaming,
    // sin cargar ni una ficha en memoria (las portadas pesan y
    // cargarlas todas dejaba la importación colgada en
    // «Importando» o cerraba la app por OOM).
    private fun readHistoryIndex(input: InputStream): Pair<Int, Set<Long>> {
        var count = 0; val chats = HashSet<Long>()
        val r = JsonReader(input.reader(Charsets.UTF_8))
        r.beginObject()
        while (r.hasNext()) {
            if (r.nextName() == "entries" && r.peek() == JsonToken.BEGIN_ARRAY) {
                r.beginArray()
                while (r.hasNext()) {
                    count++; r.beginObject()
                    while (r.hasNext()) {
                        if (r.nextName() == "chatId" &&
                            r.peek() == JsonToken.NUMBER)
                            chats.add(r.nextLong())
                        else r.skipValue()
                    }
                    r.endObject()
                }
                r.endArray()
            } else r.skipValue()
        }
        r.endObject(); return count to chats
    }

    // Importa en streaming validando primero: descifra a un
    // temporal (la etiqueta GCM se comprueba entera), lee solo
    // meta.json (con tope) y salta histórico/catálogo/sesión
    // sin cargarlos en memoria, y solo entonces aplica. Si la
    // contraseña no es o el archivo no es una copia
    // cloudtel/mediatel/wdfotos, no se toca nada. La lectura
    // del wdcat va con tiempo límite: la configuración
    // importada y verificada se devuelve aunque el wdcat
    // tarde, nunca se queda en «Importando» (Ángel, 2027-01-01).
    fun importFromStream(context: Context, data: InputStream,
                         password: String,
                         progress: (String) -> Unit = {}): ImportResult {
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
                throw Exception("El archivo no es una copia cifrada " +
                    "cloudtel/mediatel/wdfotos (falta la cabecera WDF1): " +
                    "no se ha importado nada")
            progress("Descifrando copia…")
            tmp.delete()
            try {
                Crypto.Decrypt1InputStream(buffered, password).use { plain ->
                    BufferedOutputStream(tmp.outputStream()).use { out ->
                        plain.copyTo(out, 64 * 1024)
                    }
                }
            } catch (e: AEADBadTagException) {
                throw Exception("Contraseña de la copia incorrecta: " +
                    "no se ha importado nada")
            } catch (e: Exception) {
                throw Exception("No se pudo descifrar la copia " +
                    "(${e.message}): contraseña incorrecta o archivo " +
                    "dañado, no se ha importado nada")
            }
            progress("Validando copia…")
            var meta: JSONObject? = null
            var hasCatalog = false
            var hasHistory = false
            var sessionBytes = 0L
            try {
                ZipInputStream(BufferedInputStream(tmp.inputStream())).use { input ->
                    var entry = input.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val name = entryName(entry.name)
                            when {
                                name == "meta.json" ||
                                name.endsWith("/meta.json") -> meta = JSONObject(
                                    String(readCapped(input, 16 * 1024 * 1024),
                                        Charsets.UTF_8))
                                name == "cloudtel_catalog.json" ||
                                name.endsWith("/cloudtel_catalog.json") -> {
                                    hasCatalog = true; skipFully(input) }
                                name == "wdfotos_telegram.json" ||
                                name == "mediatel_telegram.json" ||
                                name.endsWith("/wdfotos_telegram.json") ||
                                name.endsWith("/mediatel_telegram.json") -> {
                                    hasHistory = true; skipFully(input) }
                                name.startsWith("tdlib/") ||
                                name.contains("/tdlib/") ->
                                    sessionBytes += skipFully(input)
                                else -> skipFully(input)
                            }
                        }
                        entry = input.nextEntry
                    }
                }
            } catch (e: Exception) {
                throw Exception("Copia dañada o no reconocida: " +
                    "${e.message}. No se ha importado nada")
            }
            val metaJson = meta
                ?: throw Exception("Copia no reconocida: falta meta.json. " +
                    "No se ha importado nada")
            val app = metaJson.optString("app")
            if (app !in listOf("cloudtel", "wdFotos", "mediatel"))
                throw Exception("Copia no reconocida: no es de cloudtel, " +
                    "mediatel ni wdfotos. No se ha importado nada")
            // Validación completa ANTES de tocar la instalación:
            // qué canales, teléfono y contraseñas trae la copia.
            val summary = metaSummary(metaJson)
            if (summary.chats.isEmpty() && !summary.hasPhone &&
                !summary.hasPassword && !summary.hasApi &&
                sessionBytes == 0L)
                throw Exception("La copia no trae configuración " +
                    "importable (sin canales, teléfono, contraseñas " +
                    "ni sesión): no se ha importado nada")
            val hasSession = sessionBytes > 0
            // Cerrar Telegram antes de sustituir sesión o
            // credenciales; si no cierra y hay sesión que
            // restaurar, se aborta sin tocar nada.
            var sessionStale = false
            if (Td.started && !Td.close()) {
                if (hasSession) throw Exception("Telegram no terminó " +
                    "de cerrar su sesión: cierra cloudtel del todo, " +
                    "ábrela e importa de nuevo. No se ha importado nada")
                sessionStale = true
            }
            try {
                if (hasSession) {
                    progress("Restaurando sesión de Telegram…")
                    restoreSession(context, tmp)
                }
                progress("Aplicando configuración…")
                // Solo configuración, canales, contraseñas y sesión
                // de la copia. El historial NO se toma del archivo
                // importado (Ángel, 2027-01-01): la nube completa
                // se reconstruye leyendo el wdcat del canal
                // principal.
                val applied = applyMeta(context, metaJson, summary)
                Store.saveCatalog(context, Catalog())
                if (Store.secret(context, "api_id").isNotEmpty() &&
                    !sessionStale) Td.start(context)
                var wdcatError = ""
                var rebuilt = Catalog()
                when {
                    sessionStale -> wdcatError = "Configuración " +
                        "importada y verificada; cierra y abre cloudtel " +
                        "para usar la sesión y sincronizar el wdcat"
                    Service.primaryChat(context) == 0L ->
                        wdcatError = "Configuración importada y " +
                            "verificada, pero la copia no trae canal " +
                            "principal: añade uno en Ajustes y sincroniza"
                    Service.password(context).isEmpty() ->
                        wdcatError = "Configuración importada y " +
                            "verificada, pero falta la contraseña de " +
                            "cifrado: ponla en Ajustes y sincroniza el wdcat"
                    else -> {
                        progress("Leyendo el wdcat del canal…")
                        var remote: Catalog? = null
                        var fetchError = ""
                        val worker = Thread {
                            try {
                                remote = Service.fetchCatalog(context) {
                                    progress(it) }
                                if (remote == null &&
                                    !Service.lastCatalogFound && Td.ready) {
                                    Service.publishCatalog(context,
                                        Catalog())
                                    remote = Catalog()
                                }
                            } catch (e: Throwable) {
                                fetchError = e.message ?: "$e"
                            }
                        }
                        worker.isDaemon = true; worker.start()
                        worker.join(75_000)
                        when {
                            worker.isAlive -> wdcatError =
                                "Configuración importada y verificada, " +
                                "pero leer el wdcat tarda más de 75 s: " +
                                "pulsa «Sincronizar catálogo (wdcat)» " +
                                "en Ajustes para reconstruir la nube"
                            fetchError.isNotEmpty() -> wdcatError =
                                "Configuración importada y verificada; " +
                                "wdcat: $fetchError. Pulsa «Sincronizar " +
                                "catálogo (wdcat)» para reintentarlo"
                            remote != null -> rebuilt = remote!!
                            else -> wdcatError =
                                "Configuración importada y verificada; " +
                                Service.lastCatalogError.ifEmpty {
                                    "no se pudo leer el wdcat del canal" } +
                                ". Pulsa «Sincronizar catálogo " +
                                "(wdcat)» para reintentarlo"
                        }
                    }
                }
                return ImportResult(Store.chats(context).size,
                    rebuilt.nodes.count { it.isDir },
                    rebuilt.nodes.count { !it.isDir }, hasSession,
                    wdcatError, applied.phone, applied.password,
                    applied.api)
            } finally {
                if (Store.secret(context, "api_id").isNotEmpty() &&
                    !sessionStale) Td.start(context)
            }
        } finally {
            tmp.delete()
        }
    }

    private fun restoreSession(context: Context, zipFile: File) {
        val tdlibDir = File(context.filesDir, "tdlib")
        val staging = File(context.filesDir, "tdlib-import")
        val backup = File(context.filesDir, "tdlib-old")
        staging.deleteRecursively(); staging.mkdirs()
        val base = staging.canonicalPath
        var files = 0
        ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { input ->
            var entry = input.nextEntry
            while (entry != null) {
                val name = entryName(entry.name)
                val rel = when {
                    name.startsWith("tdlib/") -> name.substring(6)
                    name.contains("/tdlib/") ->
                        name.substringAfter("/tdlib/")
                    else -> null
                }
                if (!entry.isDirectory && rel != null && rel.isNotEmpty()) {
                    val target = File(staging, rel)
                    if (target.canonicalPath.startsWith(base)) {
                        target.parentFile?.mkdirs()
                        BufferedOutputStream(target.outputStream()).use { out ->
                            input.copyTo(out, 64 * 1024)
                        }
                        files++
                    } else skipFully(input)
                } else if (!entry.isDirectory) skipFully(input)
                entry = input.nextEntry
            }
        }
        if (files == 0) {
            staging.deleteRecursively()
            throw Exception("La sesión de la copia venía vacía: " +
                "no se ha sustituido la sesión actual")
        }
        // Sustitución con vuelta atrás: la sesión anterior solo
        // se borra cuando la nueva ya está en su sitio.
        backup.deleteRecursively()
        val hadOld = tdlibDir.exists()
        if (hadOld && !tdlibDir.renameTo(backup)) {
            staging.deleteRecursively()
            throw Exception("No se pudo apartar la sesión actual " +
                "para restaurar la de la copia")
        }
        if (!staging.renameTo(tdlibDir)) {
            tdlibDir.mkdirs()
            staging.walkTopDown().filter { it.isFile }.forEach { file ->
                val target = File(tdlibDir, file.relativeTo(staging).path)
                target.parentFile?.mkdirs()
                file.inputStream().use { i ->
                    BufferedOutputStream(target.outputStream()).use { o ->
                        i.copyTo(o, 64 * 1024)
                    }
                }
            }
            staging.deleteRecursively()
        }
        if (!tdlibDir.exists() || tdlibDir.walkTopDown()
                .none { it.isFile }) {
            tdlibDir.deleteRecursively()
            if (hadOld) backup.renameTo(tdlibDir)
            throw Exception("La sesión restaurada quedó vacía: " +
                "se ha recuperado la sesión anterior")
        }
        backup.deleteRecursively()
    }

    private data class MetaSummary(val chats: List<TgChat>,
        val primary: Long, val targetId: Long,
        val hasPhone: Boolean, val hasPassword: Boolean,
        val hasApi: Boolean)
    private data class Applied(val phone: Boolean,
        val password: Boolean, val api: Boolean)

    private fun chatIdOf(v: Any?): Long = when (v) {
        is Number -> v.toLong()
        is String -> v.trim().toLongOrNull() ?: 0L
        else -> 0L
    }
    private fun chatsFrom(text: String): List<TgChat> {
        if (text.isBlank()) return emptyList()
        val list = mutableListOf<TgChat>()
        try {
            val a = JSONArray(text)
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val id = chatIdOf(o.opt("chatId"))
                    .takeIf { it != 0L } ?: chatIdOf(o.opt("chat_id"))
                if (id == 0L) continue
                list.add(TgChat(id,
                    o.str("title").ifEmpty { o.str("name") }
                        .ifEmpty { o.str("displayName") },
                    o.optString("kind", "canal").ifEmpty { "canal" },
                    o.optString("customName"),
                    o.optString("typeFilter", "video"),
                    o.optInt("maxSync", 1000)))
            }
        } catch (e: Exception) { }
        return list
    }
    // Canales guardados en wdFotos: almacenamientos Telegram de
    // wd_storages_json (si llevan chat) y canal destino.
    private fun storageChats(text: String): List<TgChat> {
        if (text.isBlank()) return emptyList()
        val list = mutableListOf<TgChat>()
        try {
            val a = JSONArray(text)
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                if (!o.optString("drive")
                        .equals("Telegram", ignoreCase = true)) continue
                val f = o.optJSONObject("fields") ?: continue
                var id = 0L
                for (k in listOf("chatId", "chat_id", "targetChatId",
                    "target_chat_id", "telegramChatId", "channelId")) {
                    id = chatIdOf(f.opt(k)); if (id != 0L) break
                }
                if (id != 0L) list.add(TgChat(id,
                    o.str("name").ifEmpty { "Telegram" }))
            }
        } catch (e: Exception) { }
        return list
    }
    // Qué trae la copia, sin aplicar nada: canales de cloudtel,
    // mediatel y wdFotos unidos sin duplicar, principal,
    // destino, y si van teléfono/contraseña/api.
    private fun metaSummary(meta: JSONObject): MetaSummary {
        val prefMap = meta.optJSONObject("prefs")
        val secure = meta.optJSONObject("secure")
        fun prefText(key: String): String =
            prefMap?.optJSONObject(key)?.opt("v")?.toString() ?: ""
        val chats = mutableListOf<TgChat>()
        fun addAll(list: List<TgChat>) {
            for (c in list) if (chats.none { it.chatId == c.chatId })
                chats.add(c)
        }
        addAll(chatsFrom(prefText("cloudtel_chats")))
        addAll(chatsFrom(prefText("mediatel_channels")))
        addAll(storageChats(prefText("wd_storages_json")))
        val targetId = chatIdOf(prefMap
            ?.optJSONObject("wd_telegram_target_chat_id")?.opt("v"))
        if (targetId != 0L && chats.none { it.chatId == targetId })
            chats.add(TgChat(targetId,
                prefText("wd_telegram_target_chat_title")
                    .ifEmpty { "Canal" }))
        // Copia de wdFotos solo con bot: su chat guardado es el
        // canal destino si no hay ningún otro canal.
        val botChat = chatIdOf(secure?.optString("telegram_chat_id"))
        if (chats.isEmpty() && botChat != 0L)
            chats.add(TgChat(botChat, "Telegram"))
        val primary = chatIdOf(prefMap
            ?.optJSONObject("cloudtel_primary_chat")?.opt("v"))
        fun secureHas(vararg keys: String) =
            keys.any { secure?.optString(it)?.isNotEmpty() == true }
        return MetaSummary(chats, primary, targetId,
            secureHas("telegram_phone") ||
                prefText("telegram_phone").isNotEmpty(),
            secureHas("encryption_password_secure",
                "encryption_password") ||
                prefText("encryption_password").isNotEmpty(),
            secureHas("telegram_api_id") &&
                secureHas("telegram_api_hash"))
    }

    // Aplica meta de cloudtel, mediatel o wdfotos y verifica
    // releyendo: canales, teléfono, contraseñas y api tienen
    // que quedar guardados; si algo no quedó, error claro.
    private fun applyMeta(context: Context, meta: JSONObject,
                          summary: MetaSummary): Applied {
        val prefMap = meta.optJSONObject("prefs")
        val raw = context.getSharedPreferences("pho_prefs",
            Context.MODE_PRIVATE).edit()
        var prefEncPass = ""
        var prefPhone = ""
        if (prefMap != null) for (key in prefMap.keys()) {
            val item = prefMap.optJSONObject(key) ?: continue
            val value = item.opt("v")
            when (item.optString("t")) {
                "s" -> if ((value?.toString()?.length ?: 0) <= 200_000)
                    raw.putString(key, value?.toString() ?: "")
                "b" -> raw.putBoolean(key, value == true)
                "i" -> raw.putInt(key, (value as? Number)?.toInt() ?: 0)
                "d" -> raw.putFloat(key, (value as? Number)?.toFloat() ?: 0f)
                "l" -> { val arr = value as? JSONArray
                    val set = HashSet<String>()
                    if (arr != null) for (i in 0 until arr.length())
                        set.add(arr.optString(i))
                    raw.putStringSet(key, set) }
            }
            when (key) {
                "cloudtel_target_chat" -> Store.putLong(context,
                    "target_chat", chatIdOf(value))
                "cloudtel_chunk_mb", "mediatel_chunk_mb" ->
                    Store.putInt(context, "chunk_mb",
                        ((value as? Number)?.toInt() ?: 75)
                            .coerceIn(1, 1900))
                "cloudtel_rotation" -> Store.putBool(context,
                    "rotation", value == true)
                "cloudtel_rotation_idx" -> Store.putInt(context,
                    "rotation_idx", (value as? Number)?.toInt() ?: 0)
                "mediatel_webdav_url", "wd_telegram_webdav_url" ->
                    Store.put(context, "webdav_url",
                        value?.toString() ?: "")
                "mediatel_webdav_user", "wd_telegram_webdav_user" ->
                    Store.put(context, "webdav_user",
                        value?.toString() ?: "")
                // wdFotos antiguo: contraseña y teléfono también
                // en preferencias en claro.
                "encryption_password" ->
                    prefEncPass = value?.toString() ?: ""
                "telegram_phone" -> prefPhone = value?.toString() ?: ""
            }
        }
        raw.commit()
        val importedChats = summary.chats
        if (importedChats.isNotEmpty()) {
            val cur = Store.chats(context)
            val merged = importedChats + cur.filter { c ->
                importedChats.none { it.chatId == c.chatId } }
            Store.saveChats(context, merged)
            val prim = when {
                merged.any { it.chatId == summary.primary } ->
                    summary.primary
                merged.any { it.chatId == summary.targetId } ->
                    summary.targetId
                else -> importedChats.first().chatId }
            Store.putLong(context, "primary_chat", prim)
            if (summary.targetId != 0L &&
                merged.any { it.chatId == summary.targetId })
                Store.putLong(context, "target_chat", summary.targetId)
        }
        val secure = meta.optJSONObject("secure")
        if (secure != null) {
            val rawKeys = Store.rawSecretKeys(context).toMutableList()
            for (key in secure.keys()) {
                val value = secure.optString(key)
                if (value.isEmpty()) continue
                Store.putSecret(context, "raw_$key", value)
                if (key !in rawKeys) rawKeys.add(key)
                when {
                    key == "telegram_api_id" ->
                        Store.putSecret(context, "api_id", value)
                    key == "telegram_api_hash" ->
                        Store.putSecret(context, "api_hash", value)
                    key == "telegram_phone" ->
                        Store.putSecret(context, "phone", value)
                    key == "telegram_bot_token" ->
                        Store.putSecret(context, "bot_token", value)
                    key == "telegram_chat_id" ->
                        Store.put(context, "bot_chat_id", value)
                    key == "encryption_password_secure" ||
                    key == "encryption_password" ->
                        Store.putSecret(context,
                            "encryption_password", value)
                    key == "encryption_password_2_secure" ||
                    key == "encryption_password_2" ->
                        Store.putSecret(context,
                            "encryption_password_2", value)
                    key == "mediatel_password_prev" ->
                        Store.putSecret(context,
                            "encryption_password_prev", value)
                    key == "mediatel_password2_prev" ->
                        Store.putSecret(context,
                            "encryption_password_2_prev", value)
                    key == "mediatel_webdav_password" ||
                    key == "telegram_webdav_password" ||
                    key == "webdav_password" ->
                        Store.putSecret(context,
                            "webdav_password", value)
                    key.startsWith("mediatel_channel_password2_") ->
                        key.removePrefix("mediatel_channel_password2_")
                            .toLongOrNull()?.let {
                                Store.putSecret(context,
                                    "channel_password_2_$it", value) }
                    key.startsWith("mediatel_channel_password_") ->
                        key.removePrefix("mediatel_channel_password_")
                            .toLongOrNull()?.let {
                                Store.putSecret(context,
                                    "channel_password_$it", value) }
                    key.startsWith("mediatel_channel_access_") ->
                        key.removePrefix("mediatel_channel_access_")
                            .toLongOrNull()?.let {
                                Store.putSecret(context,
                                    "channel_access_$it", value) }
                }
            }
            Store.saveRawSecretKeys(context, rawKeys)
            // Contraseña del almacenamiento Telegram de wdFotos
            // como reserva si la copia no trae otra de cifrado.
            if (Store.secret(context, "encryption_password").isEmpty())
                secure.optString("storage_pw_telegram")
                    .takeIf { it.isNotEmpty() }?.let {
                        Store.putSecret(context,
                            "encryption_password", it) }
        }
        if (Store.secret(context, "encryption_password").isEmpty() &&
            prefEncPass.isNotEmpty())
            Store.putSecret(context, "encryption_password", prefEncPass)
        if (Store.secret(context, "phone").isEmpty() &&
            prefPhone.isNotEmpty())
            Store.putSecret(context, "phone", prefPhone)
        // Verificación releyendo lo guardado.
        val savedChats = Store.chats(context)
        val missing = importedChats.filter { c ->
            savedChats.none { it.chatId == c.chatId } }
        val phone = Store.secret(context, "phone").isNotEmpty()
        val password = Store.secret(context,
            "encryption_password").isNotEmpty()
        val api = Store.secret(context, "api_id").isNotEmpty() &&
            Store.secret(context, "api_hash").isNotEmpty()
        val problems = mutableListOf<String>()
        if (missing.isNotEmpty())
            problems.add("no quedaron guardados ${missing.size} " +
                "canal(es) de la copia")
        if (summary.hasPhone && !phone)
            problems.add("no quedó guardado el teléfono")
        if (summary.hasPassword && !password)
            problems.add("no quedó guardada la contraseña de cifrado")
        if (summary.hasApi && !api)
            problems.add("no quedaron guardados api_id/api_hash")
        if (problems.isNotEmpty())
            throw Exception("Importación incompleta: " +
                problems.joinToString("; ") +
                ". Revisa Ajustes y repite la importación")
        return Applied(phone, password, api)
    }

    // Fusión por id: gana el nodo modificado más tarde, sin
    // perder lo que ya hubiera en local y no venga en la copia.
    private fun mergeCatalog(context: Context, imported: Catalog): Catalog {
        val local = Store.loadCatalog(context)
        val byId = LinkedHashMap<String, Node>()
        for (n in local.nodes) byId[n.id] = n
        fun sig(n: Node) = n.parts.firstOrNull()?.let {
            "${if (it.chatId != 0L) it.chatId else n.sourceChatId}:${it.messageId}" }
        val bySig = HashMap<String, Node>()
        for (n in local.nodes) sig(n)?.let { bySig[it] = n }
        for (n in imported.nodes) {
            val cur = byId[n.id] ?: sig(n)?.let { bySig[it] }
            if (cur == null) { byId[n.id] = n; sig(n)?.let { bySig[it] = n } }
            else if (n.modifiedAt >= cur.modifiedAt) {
                // Gana el más reciente sin perder carpeta local ni extra.
                if (cur.parentId != "root" && !cur.parentId.startsWith("mediatel-"))
                    n.parentId = cur.parentId
                if (n.extra == null) n.extra = cur.extra
                byId.remove(cur.id); byId[n.id] = n; sig(n)?.let { bySig[it] = n }
            }
        }
        return Catalog(
            maxOf(local.revision, imported.revision),
            imported.updatedAt.ifEmpty { local.updatedAt },
            byId.values.toMutableList())
    }
}
