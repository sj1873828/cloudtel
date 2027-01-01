package com.sj1873828.cloudtel

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object Service {
    @Volatile var cancelled = false
    @Volatile var lastCatalogError = ""
    @Volatile var lastCatalogFound = false

    fun password(ctx: Context) = Store.secret(ctx, "encryption_password")
    fun password2(ctx: Context) = Store.secret(ctx, "encryption_password_2")

    // Configuración que viaja dentro del wdcat cifrado.
    fun catalogConfig(ctx: Context): org.json.JSONObject {
        val chats = Store.chats(ctx)
        return org.json.JSONObject()
            .put("chats", org.json.JSONArray().apply {
                chats.forEach { put(org.json.JSONObject()
                    .put("chatId", it.chatId).put("title", it.title)
                    .put("kind", it.kind).put("customName", it.customName)
                    .put("typeFilter", it.typeFilter).put("maxSync", it.maxSync)) }
            })
            .put("primaryChat", primaryChat(ctx))
            .put("targetChat", Store.getLong(ctx, "target_chat", 0))
            .put("chunkMb", chunkMb(ctx))
            .put("rotation", Store.getBool(ctx, "rotation", false))
    }
    // Al leer el wdcat, su configuración manda: canales y
    // ajustes se reconstruyen desde ahí. El canal principal
    // del que se leyó se conserva siempre en la lista.
    fun applyCatalogConfig(ctx: Context, cat: Catalog) {
        val cfg = cat.config ?: return
        val currentPrimary = primaryChat(ctx)
        val a = cfg.optJSONArray("chats")
        if (a != null && a.length() > 0) {
            val list = mutableListOf<TgChat>()
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                list.add(TgChat(o.optLong("chatId"), o.optString("title"),
                    o.optString("kind", "canal").ifEmpty { "canal" },
                    o.optString("customName"), o.optString("typeFilter", "video"),
                    o.optInt("maxSync", 1000)))
            }
            val clean = list.filter { it.chatId != 0L }
            if (clean.isNotEmpty()) {
                val merged = if (currentPrimary != 0L &&
                    clean.none { it.chatId == currentPrimary })
                    listOf(Store.chats(ctx).firstOrNull { it.chatId == currentPrimary }
                        ?: TgChat(currentPrimary, "Canal")) + clean else clean
                Store.saveChats(ctx, merged)
            }
        }
        val prim = cfg.optLong("primaryChat")
        if (prim != 0L && Store.chats(ctx).any { it.chatId == prim })
            Store.putLong(ctx, "primary_chat", prim)
        else if (currentPrimary != 0L)
            Store.putLong(ctx, "primary_chat", currentPrimary)
        val target = cfg.optLong("targetChat")
        if (target != 0L) Store.putLong(ctx, "target_chat", target)
        if (cfg.has("chunkMb")) Store.putInt(ctx, "chunk_mb",
            cfg.optInt("chunkMb", 75).coerceIn(1, 1900))
        if (cfg.has("rotation")) Store.putBool(ctx, "rotation",
            cfg.optBoolean("rotation", false))
    }
    fun chunkMb(ctx: Context) = Store.getInt(ctx, "chunk_mb", 75).coerceIn(1, 1900)
    fun primaryChat(ctx: Context): Long {
        val saved = Store.getLong(ctx, "primary_chat", 0)
        val chats = Store.chats(ctx)
        return if (chats.any { it.chatId == saved }) saved
               else chats.firstOrNull()?.chatId ?: 0
    }
    fun targetChat(ctx: Context): Long {
        val chats = Store.chats(ctx)
        if (chats.isEmpty()) return 0
        if (!Store.getBool(ctx, "rotation", false)) {
            val sel = Store.getLong(ctx, "target_chat", 0)
            if (chats.any { it.chatId == sel }) return sel
            return primaryChat(ctx)
        }
        val idx = Store.getInt(ctx, "rotation_idx", 0)
        Store.putInt(ctx, "rotation_idx", idx + 1)
        return chats[((idx % chats.size) + chats.size) % chats.size].chatId
    }

    private fun isWdcat(name: String) =
        Regex("^wdcat(\\s*\\(\\d+\\))?\\.bin$").matches(name.trim().lowercase())
    private fun isWdcatJson(name: String) =
        Regex("^wdcat(\\s*\\(\\d+\\))?\\.json$").matches(name.trim().lowercase())

    fun fetchCatalog(ctx: Context, progress: (String) -> Unit = {}): Catalog? {
        val chatId = primaryChat(ctx)
        if (chatId == 0L) { lastCatalogError = "Añade un canal en Ajustes"; return null }
        val pass = password(ctx)
        if (pass.isEmpty()) {
            lastCatalogError = "Pon la contraseña de cifrado en Ajustes"
            return null
        }
        if (!Td.ensure(ctx, 60_000)) {
            lastCatalogError = "Inicia sesión en Telegram en Ajustes"
            return null
        }
        Td.openChat(chatId)
        progress("Buscando wdcat cifrado en el canal…")
        var fromId = 0L
        var scanned = 0
        lastCatalogFound = false
        while (scanned < 5000) {
            val msgs = Td.history(chatId, fromId, 100)
            if (msgs.isEmpty()) break
            for (m in msgs) {
                scanned++
                val name = Td.docName(m.content)
                if (isWdcat(name) || isWdcatJson(name)) {
                    lastCatalogFound = true
                    try {
                        val f = Td.downloadWhole(chatId, m.id)
                        val cat = Catalog.parse(
                            Crypto.wdcatDecodeFile(f, pass, password2(ctx)))
                        applyCatalogConfig(ctx, cat)
                        lastCatalogError = ""
                        Store.saveCatalog(ctx, cat)
                        progress("Catálogo cargado: ${cat.nodes.size} elementos")
                        return cat
                    } catch (e: Exception) {
                        lastCatalogError = "wdcat encontrado pero no descifra: " +
                            "revisa la contraseña (${e.message})"
                    }
                }
            }
            fromId = msgs.last().id
            if (msgs.size < 100) break
        }
        if (!lastCatalogFound) lastCatalogError = "Canal nuevo sin wdcat todavía"
        return null
    }

    fun publishCatalog(ctx: Context, cat: Catalog, progress: (String) -> Unit = {}) {
        val chatId = primaryChat(ctx)
        val pass = password(ctx)
        cat.config = catalogConfig(ctx)
        cat.revision = System.currentTimeMillis()
        cat.updatedAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date())
        Store.saveCatalog(ctx, cat)
        if (chatId == 0L || pass.isEmpty()) return
        if (!Td.ensure(ctx, 60_000)) throw Exception("Telegram no está listo")
        progress("Publicando wdcat.json y wdcat.bin cifrados…")
        // wdcat.json también va cifrado (WDCAT + WDF1 en streaming):
        // en el chat de Telegram no se lee ni la estructura ni los nombres.
        // Con segunda contraseña, WDCAT versión 2: WDF1 exterior
        // (segunda) envolviendo WDF1 interior (primera).
        val pass2 = password2(ctx)
        fun writeWdcat(file: File) {
            file.outputStream().buffered().use { raw ->
                raw.write("WDCAT".toByteArray())
                raw.write(byteArrayOf(if (pass2.isEmpty()) 1 else 2, 0, 0))
                if (pass2.isEmpty()) {
                    Crypto.Encrypt1OutputStream(raw, pass).use { enc ->
                        cat.writeJson(enc) }
                } else {
                    val outer = Crypto.Encrypt1OutputStream(raw, pass2)
                    Crypto.Encrypt1OutputStream(outer, pass).use { enc ->
                        cat.writeJson(enc) }
                    outer.finish()
                }
            }
        }
        val jsonTmp = File(ctx.cacheDir, "wdcat.json"); writeWdcat(jsonTmp)
        val binTmp = File(ctx.cacheDir, "wdcat.bin"); writeWdcat(binTmp)
        val oldIds = mutableListOf<Long>()
        try {
            Td.openChat(chatId)
            var fromId = 0L; var scanned = 0
            while (scanned < 500) {
                val msgs = Td.history(chatId, fromId, 100)
                if (msgs.isEmpty()) break
                for (m in msgs) {
                    scanned++
                    val name = Td.docName(m.content)
                    if (isWdcat(name) || isWdcatJson(name)) oldIds.add(m.id)
                }
                fromId = msgs.last().id
                if (msgs.size < 100) break
            }
        } catch (e: Exception) { }
        Td.sendDocument(jsonTmp, chatId)
        Td.sendDocument(binTmp, chatId)
        if (oldIds.isNotEmpty()) {
            try { Td.deleteMessages(chatId, oldIds.toLongArray()) } catch (e: Exception) { }
        }
        jsonTmp.delete(); binTmp.delete()
        lastCatalogFound = true; lastCatalogError = ""
    }

    fun upload(ctx: Context, uri: Uri, name: String, size: Long, mime: String?,
               parentId: String, progress: (String) -> Unit): Node {
        val pass = password(ctx)
        if (pass.isEmpty()) throw Exception("Pon la contraseña de cifrado en Ajustes")
        val chatId = targetChat(ctx)
        if (chatId == 0L) throw Exception("Añade un canal de almacenamiento en Ajustes")
        if (!Td.ensure(ctx, 60_000)) throw Exception("Inicia sesión en Telegram en Ajustes")
        cancelled = false
        val mb = chunkMb(ctx)
        val chunkBytes = mb.toLong() * 1024 * 1024
        val node = Node(UUID.randomUUID().toString(), parentId, name, false,
            size = size, mimeType = mime, chunkMb = mb)
        val digest = MessageDigest.getInstance("SHA-256")
        val input: InputStream = ctx.contentResolver.openInputStream(uri)
            ?: throw Exception("No se pudo abrir el archivo")
        input.buffered().use { ins ->
            var index = 0
            var done = 0L
            val buf = ByteArray(1024 * 1024)
            while (true) {
                if (cancelled) throw Exception("Subida cancelada")
                val remoteName = UUID.randomUUID().toString().replace("-", "") + ".bin"
                val tmp = File(ctx.cacheDir, remoteName)
                var plainLen = 0L
                tmp.outputStream().buffered().use { raw ->
                    Crypto.EncryptOutputStream(raw, pass, password2(ctx)).use { enc ->
                        while (plainLen < chunkBytes) {
                            val want = minOf(buf.size.toLong(), chunkBytes - plainLen).toInt()
                            val n = ins.read(buf, 0, want)
                            if (n < 0) break
                            digest.update(buf, 0, n)
                            enc.write(buf, 0, n)
                            plainLen += n
                        }
                    }
                }
                if (plainLen == 0L && index > 0) { tmp.delete(); break }
                val pct = if (size > 0) ((done + plainLen) * 100 / size) else 100
                progress("Subiendo $name: trozo ${index + 1} · $pct %")
                val sent = Td.sendDocument(tmp, chatId)
                node.parts.add(Part(index, sent.chatId, sent.messageId, sent.fileId,
                    sent.uniqueId, remoteName, plainLen, tmp.length(),
                    if (password2(ctx).isEmpty()) "WDF1" else "WDFD"))
                tmp.delete()
                done += plainLen; index++
                if (plainLen < chunkBytes) break
            }
            node.size = done
        }
        node.sourceChatId = chatId
        node.sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        node.modifiedAt = System.currentTimeMillis()
        return node
    }

    fun download(ctx: Context, node: Node, outFile: File, progress: (String) -> Unit) {
        val pass = Store.effectivePassword(ctx,
            node.sourceChatId.takeIf { it != 0L } ?: node.parts.firstOrNull()?.chatId ?: 0)
        if (node.sourceEncrypted && pass.isEmpty())
            throw Exception("Pon la contraseña de cifrado en Ajustes")
        if (!Td.ensure(ctx, 60_000)) throw Exception("Inicia sesión en Telegram en Ajustes")
        cancelled = false
        outFile.parentFile?.mkdirs()
        val digest = MessageDigest.getInstance("SHA-256")
        outFile.outputStream().buffered().use { out ->
            val parts = node.parts.sortedBy { it.index }
            for ((i, p) in parts.withIndex()) {
                if (cancelled) throw Exception("Descarga cancelada")
                progress("Descargando ${node.name}: trozo ${i + 1} de ${parts.size}")
                val chat = if (p.chatId != 0L) p.chatId else node.sourceChatId
                val f = Td.downloadWhole(chat, p.messageId)
                val partPass = Store.effectivePassword(ctx, chat).ifEmpty { pass }
                f.inputStream().buffered().use { raw ->
                    val head = ByteArray(4); raw.mark(8)
                    var hr = 0; while (hr < 4) { val n = raw.read(head, hr, 4 - hr)
                        if (n < 0) break; hr += n }
                    raw.reset()
                    val sink = object : java.io.OutputStream() {
                        override fun write(b: Int) { digest.update(b.toByte()); out.write(b) }
                        override fun write(b: ByteArray, off: Int, len: Int) {
                            digest.update(b, off, len); out.write(b, off, len) }
                    }
                    when {
                        !node.sourceEncrypted && !Crypto.isWdf1(head) &&
                            !Crypto.isWdf2(head) && !Crypto.isWdfd(head) ->
                            raw.copyTo(sink)
                        Crypto.isWdf2(head) -> Crypto.decrypt2To(raw, sink, partPass)
                        Crypto.isWdf1(head) || Crypto.isWdfd(head) ->
                            Crypto.decrypt1OrDoubleTo(raw, sink, partPass,
                                password2(ctx))
                        else -> raw.copyTo(sink)
                    }
                }
                Td.deleteDownloadedByMessage(if (p.chatId != 0L) p.chatId else node.sourceChatId, p.messageId)
            }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        if (node.sha256 != null && node.sha256 != sha)
            throw Exception("El archivo descargado no coincide (SHA-256 distinto)")
    }

    fun deleteParts(node: Node) {
        val byChat = node.parts.groupBy { it.chatId }
        for ((chatId, parts) in byChat) {
            try { Td.deleteMessages(chatId, parts.map { it.messageId }.toLongArray()) }
            catch (e: Exception) { }
        }
    }
}
