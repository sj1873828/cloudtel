package com.sj1873828.cloudtel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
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

    // Contraseñas candidatas para descifrar al resincronizar:
    // las actuales y las anteriores guardadas al cambiarlas en
    // Ajustes, para poder reescribir todo con las nuevas.
    fun passwordCandidates(ctx: Context, chatId: Long): List<Pair<String, String>> {
        val pass = Store.effectivePassword(ctx, chatId)
        val pass2 = password2(ctx)
        val prev = Store.secret(ctx, "encryption_password_prev").ifEmpty { pass }
        val prev2 = Store.secret(ctx, "encryption_password_2_prev")
        return listOf(pass to pass2, pass to prev2, prev to pass2, prev to prev2)
            .distinct().filter { it.first.isNotEmpty() }
    }
    fun passwordsChanged(ctx: Context): Boolean {
        val prev = Store.secret(ctx, "encryption_password_prev")
        val prev2 = Store.secret(ctx, "encryption_password_2_prev")
        return (prev.isNotEmpty() && prev != password(ctx)) ||
            (prev2.isNotEmpty() && prev2 != password2(ctx))
    }

    // Descifra un trozo a un archivo temporal (WDF1, WDFD doble,
    // WDF2 o claro), probando contraseñas actuales y anteriores.
    // Lo usa el reproductor para servir el archivo trozo a trozo.
    fun decryptPartToFile(ctx: Context, node: Node, part: Part, outFile: File) {
        if (!Td.ensure(ctx, 60_000)) throw Exception("Inicia sesión en Telegram en Ajustes")
        val chat = if (part.chatId != 0L) part.chatId else node.sourceChatId
        val f = Td.downloadWhole(chat, part.messageId)
        try {
            val head = ByteArray(4)
            f.inputStream().buffered().use { raw ->
                var hr = 0; while (hr < 4) { val n = raw.read(head, hr, 4 - hr)
                    if (n < 0) break; hr += n }
            }
            outFile.parentFile?.mkdirs()
            if (!Crypto.isWdf1(head) && !Crypto.isWdf2(head) && !Crypto.isWdfd(head)) {
                f.inputStream().buffered().use { raw ->
                    outFile.outputStream().buffered().use { raw.copyTo(it) } }
                return
            }
            var last: Exception? = null
            for ((pass, pass2) in passwordCandidates(ctx, chat)) {
                try {
                    val tmp = File(outFile.parentFile, outFile.name + ".try")
                    f.inputStream().buffered().use { raw ->
                        tmp.outputStream().buffered().use { out ->
                            if (Crypto.isWdf2(head)) Crypto.decrypt2To(raw, out, pass)
                            else Crypto.decrypt1OrDoubleTo(raw, out, pass, pass2)
                        }
                    }
                    if (outFile.exists()) outFile.delete()
                    tmp.renameTo(outFile)
                    return
                } catch (e: Exception) { last = e }
            }
            throw last ?: Exception("Pon la contraseña de cifrado en Ajustes")
        } finally {
            Td.deleteDownloadedByMessage(chat, part.messageId)
        }
    }

    // Miniaturas/portadas (Ángel, 2027-01-01): imagen reducida,
    // fotograma de vídeo o portada incrustada de audio. Al subir
    // se guarda en la ficha del wdcat; para archivos antiguos se
    // genera descifrando el primer trozo y se cachea en el móvil.
    private val previewGate = java.util.concurrent.Semaphore(2)
    private fun extOfName(name: String) =
        name.substringAfterLast('.', "").lowercase()
    private fun isImageName(name: String, mime: String?) =
        (mime ?: "").startsWith("image/") || extOfName(name) in
            setOf("jpg","jpeg","png","gif","webp","bmp","heic","heif","avif")
    private fun isVideoName(name: String, mime: String?) =
        (mime ?: "").startsWith("video/") || extOfName(name) in
            setOf("mp4","mkv","avi","mov","webm","m4v","ts","mpg","mpeg","3gp")
    private fun isAudioName(name: String, mime: String?) =
        (mime ?: "").startsWith("audio/") || extOfName(name) in
            setOf("mp3","flac","ogg","opus","wav","m4a","aac","wma","aiff")
    fun isPreviewable(node: Node) = !node.isDir &&
        (isImageName(node.name, node.mimeType) ||
         isVideoName(node.name, node.mimeType) ||
         isAudioName(node.name, node.mimeType))
    private fun scaled(bmp: Bitmap, max: Int = 360): Bitmap {
        val m = maxOf(bmp.width, bmp.height)
        if (m <= max) return bmp
        val r = max.toFloat() / m
        return Bitmap.createScaledBitmap(bmp,
            maxOf(1, (bmp.width * r).toInt()),
            maxOf(1, (bmp.height * r).toInt()), true)
    }
    private fun toBase64(bmp: Bitmap): String {
        val out = ByteArrayOutputStream()
        scaled(bmp).compress(Bitmap.CompressFormat.JPEG, 78, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
    private fun decodeSampled(open: () -> InputStream?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 360)
            sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return open()?.use { BitmapFactory.decodeStream(it, null, opts) }
    }
    private fun retrieverBitmap(r: MediaMetadataRetriever,
                                name: String, mime: String?): Bitmap? {
        return if (isAudioName(name, mime)) {
            val pic = r.embeddedPicture ?: return null
            BitmapFactory.decodeByteArray(pic, 0, pic.size)
        } else {
            r.getFrameAtTime(1_000_000,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: r.getFrameAtTime(0,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: r.getFrameAtTime(-1,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
    }
    fun extractPreviewUri(ctx: Context, uri: Uri, name: String,
                          mime: String?): String? = try {
        val bmp: Bitmap? = when {
            isImageName(name, mime) -> decodeSampled {
                ctx.contentResolver.openInputStream(uri) }
            isVideoName(name, mime) || isAudioName(name, mime) -> {
                val r = MediaMetadataRetriever()
                try { r.setDataSource(ctx, uri); retrieverBitmap(r, name, mime) }
                finally { try { r.release() } catch (e: Exception) { } }
            }
            else -> null
        }
        bmp?.let { toBase64(it) }
    } catch (e: Exception) { null }
    fun extractPreviewFile(file: File, name: String, mime: String?): String? =
        try {
            val bmp: Bitmap? = when {
                isImageName(name, mime) -> decodeSampled {
                    file.inputStream().buffered() }
                isVideoName(name, mime) || isAudioName(name, mime) -> {
                    val r = MediaMetadataRetriever()
                    try { r.setDataSource(file.absolutePath)
                        retrieverBitmap(r, name, mime) }
                    finally { try { r.release() } catch (e: Exception) { } }
                }
                else -> null
            }
            bmp?.let { toBase64(it) }
        } catch (e: Exception) { null }

    // Miniatura para pintar en lista/cuadrícula: primero la del
    // wdcat, luego la caché local, y si no hay, se genera
    // descifrando el primer trozo (archivos subidos antes).
    fun previewBitmap(ctx: Context, node: Node): Bitmap? {
        if (!isPreviewable(node)) return null
        val cache = File(File(ctx.cacheDir, "previews").apply { mkdirs() },
            node.id + ".jpg")
        if (cache.isFile && cache.length() > 0)
            BitmapFactory.decodeFile(cache.absolutePath)?.let { return it }
        node.preview?.let { b64 ->
            try {
                val bytes = Base64.decode(b64, Base64.NO_WRAP)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { bmp ->
                    try { cache.writeBytes(bytes) } catch (e: Exception) { }
                    return bmp
                }
            } catch (e: Exception) { }
        }
        val first = node.parts.minByOrNull { it.index } ?: return null
        // No descargar un trozo enorme solo por la miniatura.
        if (first.remoteSize > 90_000_000L) return null
        if (!previewGate.tryAcquire()) return null
        val tmp = File(ctx.cacheDir, "preview-src-${node.id}.tmp")
        try {
            val bmp: Bitmap? = if (isImageName(node.name, node.mimeType) &&
                node.parts.size > 1) {
                if (node.size > 25_000_000L) return null
                download(ctx, node, tmp) { }
                decodeSampled { tmp.inputStream().buffered() }
            } else {
                decryptPartToFile(ctx, node, first, tmp)
                when {
                    isImageName(node.name, node.mimeType) ->
                        decodeSampled { tmp.inputStream().buffered() }
                    else -> {
                        val r = MediaMetadataRetriever()
                        try { r.setDataSource(tmp.absolutePath)
                            retrieverBitmap(r, node.name, node.mimeType) }
                        finally { try { r.release() } catch (e: Exception) { } }
                    }
                }
            }
            if (bmp == null) return null
            val small = scaled(bmp)
            try {
                cache.outputStream().buffered().use {
                    small.compress(Bitmap.CompressFormat.JPEG, 78, it) }
            } catch (e: Exception) { }
            return small
        } catch (e: Exception) {
            return null
        } finally {
            tmp.delete(); previewGate.release()
        }
    }

    fun upload(ctx: Context, uri: Uri, name: String, size: Long, mime: String?,
               parentId: String, progress: (String) -> Unit): Node {
        val preview = extractPreviewUri(ctx, uri, name, mime)
        val input: InputStream = ctx.contentResolver.openInputStream(uri)
            ?: throw Exception("No se pudo abrir el archivo")
        return input.use { uploadStream(ctx, it, name, size, mime, parentId,
            targetChat(ctx), progress, preview) }
    }
    fun uploadFile(ctx: Context, file: File, name: String, mime: String?,
                   parentId: String, progress: (String) -> Unit): Node {
        val preview = extractPreviewFile(file, name, mime)
        return file.inputStream().buffered().use { uploadStream(ctx, it, name,
            file.length(), mime, parentId, targetChat(ctx), progress, preview) }
    }

    fun uploadStream(ctx: Context, input: InputStream, name: String, size: Long,
                     mime: String?, parentId: String, chatId: Long,
                     progress: (String) -> Unit,
                     preview: String? = null): Node {
        val pass = password(ctx)
        if (pass.isEmpty()) throw Exception("Pon la contraseña de cifrado en Ajustes")
        if (chatId == 0L) throw Exception("Añade un canal de almacenamiento en Ajustes")
        if (!Td.ensure(ctx, 60_000)) throw Exception("Inicia sesión en Telegram en Ajustes")
        cancelled = false
        val mb = chunkMb(ctx)
        val chunkBytes = mb.toLong() * 1024 * 1024
        val node = Node(UUID.randomUUID().toString(), parentId, name, false,
            size = size, mimeType = mime, chunkMb = mb)
        node.preview = preview
        val digest = MessageDigest.getInstance("SHA-256")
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
        if (!Td.ensure(ctx, 60_000)) throw Exception("Inicia sesión en Telegram en Ajustes")
        cancelled = false
        outFile.parentFile?.mkdirs()
        val digest = MessageDigest.getInstance("SHA-256")
        outFile.outputStream().buffered().use { out ->
            val parts = node.parts.sortedBy { it.index }
            for ((i, p) in parts.withIndex()) {
                if (cancelled) throw Exception("Descarga cancelada")
                progress("Descargando ${node.name}: trozo ${i + 1} de ${parts.size}")
                val tmp = File(ctx.cacheDir, "part-${node.id}-$i.tmp")
                decryptPartToFile(ctx, node, p, tmp)
                tmp.inputStream().buffered().use { raw ->
                    val buf = ByteArray(1024 * 1024)
                    while (true) {
                        val n = raw.read(buf); if (n < 0) break
                        digest.update(buf, 0, n); out.write(buf, 0, n)
                    }
                }
                tmp.delete()
            }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        if (node.sha256 != null && node.sha256 != sha)
            throw Exception("El archivo descargado no coincide (SHA-256 distinto)")
    }

    // Sincronizar todo (Ángel, 2027-01-01): resincroniza el
    // contenido completo de la nube. Lo que no esté cifrado se
    // cifra, lo cifrado con una contraseña pasa a doble si hay
    // segunda, y si se puso una segunda contraseña nueva (o se
    // cambió alguna) se reescribe todo con las nuevas. Cada
    // archivo reescrito se guarda en el wdcat al terminar, y al
    // final el wdcat se republica con las contraseñas actuales.
    fun resyncAll(ctx: Context, cat: Catalog, progress: (String) -> Unit): String {
        if (password(ctx).isEmpty())
            throw Exception("Pon la contraseña de cifrado en Ajustes")
        if (!Td.ensure(ctx, 60_000)) throw Exception("Inicia sesión en Telegram en Ajustes")
        cancelled = false
        val desired = if (password2(ctx).isEmpty()) "WDF1" else "WDFD"
        val changed = passwordsChanged(ctx)
        val files = cat.nodes.filter { !it.isDir && it.parts.isNotEmpty() }
        var rewritten = 0; var already = 0
        val errors = mutableListOf<String>()
        for ((idx, node) in files.withIndex()) {
            if (cancelled) throw Exception("Sincronización cancelada")
            val needs = changed || !node.sourceEncrypted ||
                node.parts.any { it.format != desired }
            if (!needs) { already++; continue }
            progress("Sincronizando ${idx + 1} de ${files.size}: ${node.name}")
            val tmp = File(ctx.cacheDir, "resync-${node.id}.tmp")
            try {
                download(ctx, node, tmp) { s -> progress(s) }
                val chat = node.sourceChatId.takeIf { it != 0L }
                    ?: node.parts.firstOrNull()?.chatId?.takeIf { it != 0L }
                    ?: targetChat(ctx)
                val fresh = tmp.inputStream().buffered().use { ins ->
                    uploadStream(ctx, ins, node.name, tmp.length(),
                        node.mimeType, node.parentId, chat,
                        { s -> progress(s) },
                        node.preview ?: extractPreviewFile(tmp, node.name,
                            node.mimeType))
                }
                val oldParts = node.parts.toList()
                node.parts.clear(); node.parts.addAll(fresh.parts)
                node.sourceEncrypted = true
                node.sourceChatId = chat
                node.chunkMb = fresh.chunkMb
                node.size = fresh.size
                node.sha256 = fresh.sha256
                node.modifiedAt = System.currentTimeMillis()
                deleteParts(Node(node.id, node.parentId, node.name, false)
                    .apply { parts.addAll(oldParts) })
                publishCatalog(ctx, cat) { s -> progress(s) }
                rewritten++
            } catch (e: Exception) {
                errors.add("${node.name}: ${e.message}")
            } finally { tmp.delete() }
        }
        publishCatalog(ctx, cat) { s -> progress(s) }
        if (errors.isEmpty()) {
            Store.putSecret(ctx, "encryption_password_prev", "")
            Store.putSecret(ctx, "encryption_password_2_prev", "")
        }
        return "Sincronizado: $rewritten archivo(s) reescrito(s) " +
            "con $desired, $already ya correcto(s)" +
            if (errors.isEmpty()) ", wdcat actualizado"
            else ". Errores (${errors.size}): " + errors.take(5).joinToString(" · ")
    }

    fun deleteParts(node: Node) {
        val byChat = node.parts.groupBy { it.chatId }
        for ((chatId, parts) in byChat) {
            try { Td.deleteMessages(chatId, parts.map { it.messageId }.toLongArray()) }
            catch (e: Exception) { }
        }
    }
}
