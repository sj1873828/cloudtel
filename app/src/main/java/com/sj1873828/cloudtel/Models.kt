package com.sj1873828.cloudtel

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

internal fun JSONObject.strOrNull(k: String): String? =
    if (isNull(k)) null else optString(k).trim()
        .takeIf { it.isNotEmpty() && it.lowercase() != "null" }
internal fun JSONObject.str(k: String, d: String = ""): String = strOrNull(k) ?: d

object MsgId {
    fun td(id: Long): Long =
        if (id == 0L || (id >= 1_048_576L && id % 1_048_576L == 0L)) id else id shl 20
}

data class TgChat(val chatId: Long, val title: String, val kind: String = "canal",
    val customName: String = "", val typeFilter: String = "video", val maxSync: Int = 1000) {
    val displayName get() = customName.trim().ifEmpty { title }
}

data class Part(
    val index: Int, val chatId: Long, val messageId: Long, val fileId: String?,
    val uniqueId: String?, val remoteName: String?, val size: Long,
    val remoteSize: Long, val format: String?
) {
    fun json() = JSONObject().put("index", index).put("chatId", chatId)
        .put("messageId", messageId).put("fileId", fileId ?: JSONObject.NULL)
        .put("fileUniqueId", uniqueId ?: JSONObject.NULL)
        .put("remoteName", remoteName ?: JSONObject.NULL)
        .put("size", size).put("remoteSize", remoteSize)
        .put("format", format ?: JSONObject.NULL)
    companion object {
        fun from(o: JSONObject) = Part(o.optInt("index"), o.optLong("chatId"),
            MsgId.td(o.optLong("messageId")), o.strOrNull("fileId"),
            o.strOrNull("fileUniqueId"), o.strOrNull("remoteName"),
            o.optLong("size"), o.optLong("remoteSize"), o.strOrNull("format"))
    }
}

data class Node(
    var id: String, var parentId: String, var name: String, var isDir: Boolean,
    var size: Long = 0, var mimeType: String? = null,
    var createdAt: Long = System.currentTimeMillis(),
    var modifiedAt: Long = System.currentTimeMillis(),
    var trashed: Boolean = false, var favorite: Boolean = false,
    var chunkMb: Int = 75, var sha256: String? = null,
    val parts: MutableList<Part> = mutableListOf(),
    var sourceChatId: Long = 0, var sourceEncrypted: Boolean = true,
    var extra: String? = null,
    // Miniatura/portada JPEG en base64 (Ángel, 2027-01-01):
    // imágenes, fotograma de vídeo o portada de audio, dentro
    // del wdcat cifrado para verse en cualquier dispositivo.
    var preview: String? = null
) {
    fun json(): JSONObject {
        val o = JSONObject()
        o.put("id", id); o.put("parentId", parentId); o.put("name", name)
        o.put("isDir", isDir); o.put("size", size)
        o.put("mimeType", mimeType ?: JSONObject.NULL)
        o.put("createdAt", createdAt); o.put("modifiedAt", modifiedAt)
        o.put("trashed", trashed); o.put("favorite", favorite)
        o.put("chunkMb", chunkMb); o.put("sha256", sha256 ?: JSONObject.NULL)
        o.put("encrypted", if (isDir) false else sourceEncrypted)
        o.put("sourceChatId", sourceChatId)
        o.put("extra", extra?.let { try { JSONObject(it) } catch (e: Exception) { JSONObject.NULL } } ?: JSONObject.NULL)
        o.put("preview", preview ?: JSONObject.NULL)
        o.put("parts", JSONArray().apply { parts.forEach { put(it.json()) } })
        return o
    }
    companion object {
        fun from(o: JSONObject): Node {
            val n = Node(o.str("id"), o.str("parentId", "root"), o.str("name"),
                o.optBoolean("isDir"), o.optLong("size"), o.strOrNull("mimeType"),
                o.optLong("createdAt"), o.optLong("modifiedAt"),
                o.optBoolean("trashed"), o.optBoolean("favorite"),
                o.optInt("chunkMb", 75), o.strOrNull("sha256"))
            n.sourceChatId = o.optLong("sourceChatId")
            n.sourceEncrypted = o.optBoolean("encrypted", true)
            n.extra = o.optJSONObject("extra")?.toString()
            n.preview = o.strOrNull("preview")
            val p = o.optJSONArray("parts")
            if (p != null) for (i in 0 until p.length()) n.parts.add(Part.from(p.getJSONObject(i)))
            n.parts.sortBy { it.index }
            return n
        }
    }
}

data class Catalog(
    var revision: Long = 0, var updatedAt: String = "",
    val nodes: MutableList<Node> = mutableListOf(),
    // Configuración de la nube dentro del wdcat (Ángel,
    // 2027-01-01): canales, principal, destino, troceo y
    // rotación. El wdcat es la fuente de verdad completa:
    // otro dispositivo lo lee primero y reconstruye carpetas,
    // archivos y canales sin tomar el historial de una copia
    // importada. Las contraseñas NO van aquí.
    var config: JSONObject? = null
) {
    fun writeJson(out: OutputStream) {
        fun w(t: String) { out.write(t.toByteArray(Charsets.UTF_8)) }
        w("{\"format\":\"cloudtel-wdcat\",\"version\":1,\"revision\":" + revision +
            ",\"updatedAt\":" + JSONObject.quote(updatedAt) +
            ",\"config\":" + (config?.toString() ?: "null") + ",\"nodes\":[")
        nodes.forEachIndexed { i, n -> if (i > 0) w(","); w(n.json().toString()) }
        w("]}")
        out.flush()
    }
    companion object {
        fun parse(s: String): Catalog {
            val o = JSONObject(s)
            val c = Catalog(o.optLong("revision"), o.str("updatedAt"))
            c.config = o.optJSONObject("config")
            val a = o.optJSONArray("nodes")
            if (a != null) for (i in 0 until a.length()) c.nodes.add(Node.from(a.getJSONObject(i)))
            return c
        }
    }
}

object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("cloudtel", Context.MODE_PRIVATE)
    fun get(c: Context, k: String, d: String = "") = prefs(c).getString(k, d) ?: d
    fun put(c: Context, k: String, v: String) { prefs(c).edit().putString(k, v).commit() }
    fun getBool(c: Context, k: String, d: Boolean) = prefs(c).getBoolean(k, d)
    fun putBool(c: Context, k: String, v: Boolean) { prefs(c).edit().putBoolean(k, v).apply() }
    fun getInt(c: Context, k: String, d: Int) = prefs(c).getInt(k, d)
    fun putInt(c: Context, k: String, v: Int) { prefs(c).edit().putInt(k, v).apply() }
    fun getLong(c: Context, k: String, d: Long) = prefs(c).getLong(k, d)
    fun putLong(c: Context, k: String, v: Long) { prefs(c).edit().putLong(k, v).apply() }

    private fun key(): javax.crypto.SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry("cloudtel", null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder("cloudtel",
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return g.generateKey()
    }
    fun secret(c: Context, k: String): String {
        val raw = get(c, "sec_$k"); if (raw.isEmpty()) return ""
        return try {
            val b = Base64.decode(raw, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b.copyOfRange(0, 12)))
            String(cipher.doFinal(b.copyOfRange(12, b.size)), Charsets.UTF_8)
        } catch (e: Exception) { "" }
    }
    fun putSecret(c: Context, k: String, v: String) {
        if (v.isEmpty()) { put(c, "sec_$k", ""); return }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        put(c, "sec_$k", Base64.encodeToString(
            cipher.iv + cipher.doFinal(v.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP))
    }
    fun rawSecretKeys(c: Context): List<String> =
        get(c, "raw_secret_keys").split("\n").filter { it.isNotEmpty() }
    fun saveRawSecretKeys(c: Context, keys: List<String>) =
        put(c, "raw_secret_keys", keys.joinToString("\n"))
    fun channelPassword(c: Context, chatId: Long) = secret(c, "channel_password_$chatId")
    fun effectivePassword(c: Context, chatId: Long): String =
        if (chatId == 0L) secret(c, "encryption_password")
        else channelPassword(c, chatId).ifEmpty { secret(c, "encryption_password") }
    fun chats(c: Context): MutableList<TgChat> {
        val out = mutableListOf<TgChat>()
        try {
            val a = JSONArray(get(c, "chats", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(TgChat(o.getLong("chatId"), o.optString("title"),
                    o.optString("kind", "canal").ifEmpty { "canal" },
                    o.optString("customName"), o.optString("typeFilter", "video"),
                    o.optInt("maxSync", 1000)))
            }
        } catch (e: Exception) { }
        return out
    }
    fun saveChats(c: Context, list: List<TgChat>) =
        put(c, "chats", JSONArray().apply {
            list.forEach { put(JSONObject().put("chatId", it.chatId).put("title", it.title)
                .put("kind", it.kind).put("customName", it.customName)
                .put("typeFilter", it.typeFilter).put("maxSync", it.maxSync)) }
        }.toString())
    fun catalogFile(c: Context) = File(c.filesDir, "catalog.json")
    fun loadCatalog(c: Context): Catalog {
        val f = catalogFile(c)
        return try { if (f.exists()) Catalog.parse(f.readText()) else Catalog() }
        catch (e: Exception) { Catalog() }
    }
    fun saveCatalog(c: Context, cat: Catalog) {
        catalogFile(c).outputStream().buffered().use { cat.writeJson(it) }
    }
}
