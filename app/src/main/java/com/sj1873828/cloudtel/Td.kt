package com.sj1873828.cloudtel

import android.content.Context
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object Td {
    @Volatile var authState = "closed"; private set
    @Volatile var lastError = ""; private set
    @Volatile private var client: Client? = null
    private var ctx: Context? = null
    private val waiters = ConcurrentHashMap<Long, CompletableFuture<TdApi.Message>>()
    private val early = ConcurrentHashMap<Long, TdApi.Message>()
    private val earlyErr = ConcurrentHashMap<Long, String>()
    val ready get() = authState == "ready"
    val started get() = client != null

    fun start(context: Context) {
        ctx = context.applicationContext
        if (client != null) return
        authState = "starting"
        client = Client.create({ u -> onUpdate(u) },
            { e -> lastError = e.message ?: "$e" },
            { e -> lastError = e.message ?: "$e" })
    }
    private fun onUpdate(u: TdApi.Object) {
        when (u) {
            is TdApi.UpdateAuthorizationState -> onAuth(u.authorizationState)
            is TdApi.UpdateMessageSendSucceeded -> {
                val w = waiters.remove(u.oldMessageId)
                if (w != null) w.complete(u.message) else early[u.oldMessageId] = u.message
            }
            is TdApi.UpdateMessageSendFailed -> {
                val w = waiters.remove(u.oldMessageId)
                val msg = u.error?.message ?: "envío fallido"
                if (w != null) w.completeExceptionally(Exception(msg)) else earlyErr[u.oldMessageId] = msg
            }
        }
    }
    private fun onAuth(s: TdApi.AuthorizationState) {
        authState = when (s) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> { Thread { sendParams() }.start(); "waitParameters" }
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                Thread {
                    try {
                        val c = ctx
                        if (c != null && Store.secret(c, "phone").isNotEmpty())
                            submitPhone(Store.secret(c, "phone"))
                    } catch (e: Exception) { lastError = e.message ?: "$e" }
                }.start(); "waitPhone"
            }
            is TdApi.AuthorizationStateWaitCode -> "waitCode"
            is TdApi.AuthorizationStateWaitPassword -> "waitPassword"
            is TdApi.AuthorizationStateReady -> { lastError = ""; "ready" }
            is TdApi.AuthorizationStateLoggingOut -> "loggingOut"
            is TdApi.AuthorizationStateClosing, is TdApi.AuthorizationStateClosed -> { client = null; "closed" }
            else -> authState
        }
    }
    private fun sendParams() {
        val c = ctx ?: return
        try {
            val dir = File(c.filesDir, "tdlib").apply { mkdirs() }
            request(TdApi.SetTdlibParameters(false, dir.absolutePath, dir.absolutePath,
                ByteArray(0), true, true, true, false,
                Store.secret(c, "api_id").toIntOrNull() ?: 0,
                Store.secret(c, "api_hash"), "es", "Android", "",
                CloudtelBackup.appVersion(c)))
        } catch (e: Exception) { lastError = e.message ?: "$e"; authState = "error" }
    }
    fun request(f: TdApi.Function<*>): TdApi.Object {
        val cur = client ?: throw Exception("Telegram no arrancado")
        val fut = CompletableFuture<TdApi.Object>()
        cur.send(f) { fut.complete(it) }
        val r = fut.get(3, TimeUnit.MINUTES)
        if (r is TdApi.Error) throw Exception("Telegram: ${r.message ?: r.code}")
        return r
    }
    fun ensure(context: Context, timeoutMs: Long = 25_000): Boolean {
        if (ready) return true
        if (client != null && authState in listOf("closed", "error")) {
            client = null; authState = "closed"
        }
        start(context)
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (ready) return true
            if (authState in listOf("waitCode", "waitPassword")) return false
            Thread.sleep(200)
        }
        return ready
    }
    fun submitPhone(phone: String) = request(TdApi.SetAuthenticationPhoneNumber(
        phone.trim(),
        TdApi.PhoneNumberAuthenticationSettings(false, false, false, false, false, null, emptyArray())))
    fun submitCode(code: String) = request(TdApi.CheckAuthenticationCode(code.trim()))
    fun submitPassword(p: String) = request(TdApi.CheckAuthenticationPassword(p))
    fun close(): Boolean { try { client?.send(TdApi.Close()) { } } catch (e: Exception) { }
        val end = System.currentTimeMillis() + 20_000
        while (client != null && System.currentTimeMillis() < end) Thread.sleep(100)
        val closed = client == null
        if (closed) authState = "closed"
        return closed }
    fun logout() { if (started) request(TdApi.LogOut()) }

    fun listChats(limit: Int): List<TgChat> {
        val out = mutableListOf<TgChat>()
        try {
            val me = request(TdApi.GetMe()) as TdApi.User
            val saved = (request(TdApi.CreatePrivateChat(me.id, false)) as TdApi.Chat).id
            out.add(TgChat(saved, "Mensajes guardados", "contacto"))
        } catch (e: Exception) { }
        try { request(TdApi.LoadChats(TdApi.ChatListMain(), limit)) } catch (e: Exception) { }
        val chats = request(TdApi.GetChats(TdApi.ChatListMain(), limit)) as TdApi.Chats
        for (id in chats.chatIds ?: LongArray(0)) {
            if (out.any { it.chatId == id }) continue
            try {
                val chat = request(TdApi.GetChat(id)) as TdApi.Chat
                if (chat.type is TdApi.ChatTypeSecret) continue
                val t = chat.title?.trim().orEmpty()
                val kind = when (val ty = chat.type) {
                    is TdApi.ChatTypePrivate -> "contacto"
                    is TdApi.ChatTypeBasicGroup -> "grupo"
                    is TdApi.ChatTypeSupergroup ->
                        if (ty.isChannel) "canal" else "grupo"
                    else -> "canal"
                }
                if (t.isNotEmpty()) out.add(TgChat(id, t, kind))
            } catch (e: Exception) { }
        }
        return out
    }
    data class Sent(val messageId: Long, val chatId: Long, val fileId: String?, val uniqueId: String?)
    fun sendDocument(file: File, chatId: Long): Sent {
        require(file.length() <= 2_000_000_000L) { "Archivo mayor de 2 GB" }
        val content = TdApi.InputMessageDocument(
            TdApi.InputDocument(TdApi.InputFileLocal(file.absolutePath), null, true),
            TdApi.FormattedText("", emptyArray()))
        val sent = request(TdApi.SendMessage(chatId, null, null, null, null, content)) as TdApi.Message
        val temp = sent.id
        val msg: TdApi.Message = when {
            early.containsKey(temp) -> early.remove(temp)!!
            earlyErr.containsKey(temp) -> throw Exception("Telegram: ${earlyErr.remove(temp)}")
            else -> {
                val w = CompletableFuture<TdApi.Message>(); waiters[temp] = w
                val e = early.remove(temp); val err = earlyErr.remove(temp)
                when {
                    e != null -> { waiters.remove(temp); e }
                    err != null -> { waiters.remove(temp); throw Exception("Telegram: $err") }
                    else -> try { w.get(90, TimeUnit.MINUTES) }
                        catch (ex: Exception) {
                            waiters.remove(temp)
                            throw Exception("Subida sin confirmar: ${ex.message}")
                        }
                }
            }
        }
        val doc = (msg.content as? TdApi.MessageDocument)?.document?.document
        return Sent(msg.id, if (msg.chatId != 0L) msg.chatId else chatId,
            doc?.remote?.id, doc?.remote?.uniqueId)
    }
    fun deleteMessages(chatId: Long, ids: LongArray) {
        if (ids.isNotEmpty()) request(TdApi.DeleteMessages(chatId, ids, true))
    }
    fun openChat(chatId: Long) {
        try { request(TdApi.OpenChat(chatId)) } catch (e: Exception) { }
        try { request(TdApi.GetChat(chatId)) } catch (e: Exception) { }
    }
    fun history(chatId: Long, fromId: Long, limit: Int): Array<TdApi.Message> {
        val r = request(TdApi.GetChatHistory(chatId, fromId, 0, limit, false)) as TdApi.Messages
        return r.messages ?: emptyArray()
    }
    fun message(chatId: Long, id: Long) = request(TdApi.GetMessage(chatId, id)) as TdApi.Message
    fun fileOf(content: TdApi.MessageContent?): TdApi.File? = when (content) {
        is TdApi.MessageDocument -> content.document?.document
        is TdApi.MessagePhoto -> content.photo?.sizes?.lastOrNull()?.photo
        is TdApi.MessageVideo -> content.video?.video
        is TdApi.MessageAnimation -> content.animation?.animation
        is TdApi.MessageAudio -> content.audio?.audio
        is TdApi.MessageSticker -> content.sticker?.sticker
        is TdApi.MessageVideoNote -> content.videoNote?.video
        else -> null
    }
    fun docName(content: TdApi.MessageContent?): String =
        (content as? TdApi.MessageDocument)?.document?.fileName ?: ""
    fun downloadWhole(chatId: Long, messageId: Long,
                      progress: ((Long, Long) -> Unit)? = null): File {
        val msg = message(chatId, messageId)
        val f = fileOf(msg.content) ?: throw Exception("El mensaje no contiene archivo")
        return downloadWholeById(f.id, progress)
    }
    fun downloadWholeById(fileId: Int, progress: ((Long, Long) -> Unit)? = null): File {
        fun done(f: TdApi.File): File? {
            val p = f.local?.path
            if (f.local?.isDownloadingCompleted == true && !p.isNullOrEmpty()) {
                val x = File(p); if (x.isFile && x.length() > 0) return x
            }
            return null
        }
        var cur = request(TdApi.GetFile(fileId)) as TdApi.File
        done(cur)?.let { return it }
        val total = if (cur.expectedSize > 0) cur.expectedSize else cur.size
        request(TdApi.DownloadFile(fileId, 32, 0, 0, false))
        val end = System.currentTimeMillis() + 90L * 60 * 1000
        while (System.currentTimeMillis() < end) {
            Thread.sleep(700)
            cur = request(TdApi.GetFile(fileId)) as TdApi.File
            progress?.invoke(cur.local?.downloadedSize ?: 0, total)
            done(cur)?.let { return it }
            if (cur.local?.isDownloadingActive != true && cur.local?.canBeDownloaded == true)
                request(TdApi.DownloadFile(fileId, 32, 0, 0, false))
        }
        throw Exception("Descarga sin completar")
    }
    fun deleteDownloadedByMessage(chatId: Long, messageId: Long) {
        try {
            val f = fileOf(message(chatId, messageId).content) ?: return
            request(TdApi.DeleteFile(f.id))
        } catch (e: Exception) { }
    }
}
