package com.sj1873828.cloudtel

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object Crypto {
    private const val ITER = 120_000
    private val AAD1 = "wdFotos-telegram-v1".toByteArray()
    private val AAD2 = "wdFotos-telegram-v2".toByteArray()
    private val rnd = SecureRandom()

    fun key(password: String, salt: ByteArray): SecretKeySpec {
        var u = hmac(password.toByteArray(Charsets.UTF_8), salt + byteArrayOf(0, 0, 0, 1))
        val out = u.copyOf()
        repeat(ITER - 1) {
            u = hmac(password.toByteArray(Charsets.UTF_8), u)
            for (i in out.indices) out[i] = (out[i].toInt() xor u[i].toInt()).toByte()
        }
        return SecretKeySpec(out, "AES")
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        return m.doFinal(data)
    }

    fun isWdf1(b: ByteArray) = b.size >= 4 && String(b, 0, 4) == "WDF1"
    fun isWdf2(b: ByteArray) = b.size >= 4 && String(b, 0, 4) == "WDF2"
    // WDFD: doble cifrado opcional (Ángel, 2027-01-01). Marca
    // WDFD + WDF1 exterior con la segunda contraseña envolviendo
    // un WDF1 interior con la primera. Sin segunda contraseña se
    // sigue escribiendo WDF1 normal, compatible con mediatel.
    fun isWdfd(b: ByteArray) = b.size >= 4 && String(b, 0, 4) == "WDFD"

    class EncryptOutputStream(out: OutputStream, password: String,
                              password2: String) : OutputStream() {
        private val outer: Encrypt1OutputStream?
        private val inner: Encrypt1OutputStream
        init {
            if (password2.isEmpty()) {
                outer = null; inner = Encrypt1OutputStream(out, password)
            } else {
                out.write("WDFD".toByteArray())
                outer = Encrypt1OutputStream(out, password2)
                inner = Encrypt1OutputStream(outer, password)
            }
        }
        override fun write(b: Int) { inner.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { inner.write(b, off, len) }
        override fun flush() { inner.flush() }
        override fun close() {
            inner.finish(); outer?.finish()
            inner.close()
        }
    }

    // Descifra WDFD/WDF1 a out en streaming. WDFD exige la
    // segunda contraseña; WDF1 antiguo se lee solo con la primera.
    fun decrypt1OrDoubleTo(input: InputStream, out: OutputStream,
                           password: String, password2: String) {
        val head = ByteArray(4)
        val buffered = java.io.BufferedInputStream(input)
        buffered.mark(8)
        var read = 0
        while (read < 4) {
            val n = buffered.read(head, read, 4 - read)
            if (n < 0) break; read += n
        }
        if (isWdfd(head)) {
            require(password2.isNotEmpty()) {
                "Este archivo lleva doble cifrado: pon la segunda " +
                "contraseña en Ajustes" }
            val outerPlain = Decrypt1InputStream(buffered, password2)
            Decrypt1InputStream(outerPlain, password).use { it.copyTo(out) }
        } else {
            buffered.reset()
            Decrypt1InputStream(buffered, password).use { it.copyTo(out) }
        }
        out.flush()
    }

    class Encrypt1OutputStream(private val out: OutputStream, password: String) : OutputStream() {
        private val cipher: Cipher
        private var finished = false
        init {
            val salt = ByteArray(16).also(rnd::nextBytes)
            val nonce = ByteArray(12).also(rnd::nextBytes)
            cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, nonce))
            cipher.updateAAD(AAD1)
            out.write("WDF1".toByteArray()); out.write(salt); out.write(nonce)
        }
        override fun write(b: Int) { write(byteArrayOf(b.toByte())) }
        override fun write(b: ByteArray, off: Int, len: Int) {
            val enc = cipher.update(b, off, len)
            if (enc != null && enc.isNotEmpty()) out.write(enc)
        }
        override fun flush() { out.flush() }
        fun finish() {
            if (finished) return; finished = true
            val tail = cipher.doFinal()
            if (tail.isNotEmpty()) out.write(tail)
            out.flush()
        }
        override fun close() { finish(); out.close() }
    }

    class Decrypt1InputStream(private val input: InputStream, password: String) : InputStream() {
        private val cipher: Cipher
        private var plain = ByteArray(0)
        private var pos = 0
        private var ended = false
        init {
            val head = ByteArray(32); var read = 0
            while (read < 32) {
                val n = input.read(head, read, 32 - read)
                require(n > 0) { "No es un archivo cifrado WDF1" }; read += n
            }
            require(isWdf1(head)) { "No es un archivo cifrado WDF1" }
            cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(password, head.copyOfRange(4, 20)),
                GCMParameterSpec(128, head.copyOfRange(20, 32)))
            cipher.updateAAD(AAD1)
        }
        private fun fill(): Boolean {
            if (pos < plain.size) return true
            if (ended) return false
            val buf = ByteArray(64 * 1024)
            val n = input.read(buf)
            plain = if (n < 0) { ended = true; cipher.doFinal() }
                    else cipher.update(buf, 0, n) ?: ByteArray(0)
            pos = 0
            return plain.isNotEmpty() || fill()
        }
        override fun read(): Int = if (!fill()) -1 else plain[pos++].toInt() and 255
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!fill()) return -1
            val n = minOf(len, plain.size - pos)
            plain.copyInto(b, off, pos, pos + n); pos += n
            return n
        }
        override fun close() { input.close() }
    }

    // WDF2 de mediatel/ytdltel: bloques GCM de 1 MiB con nonce
    // derivado; se descifra bloque a bloque en streaming.
    fun decrypt2To(input: InputStream, out: OutputStream, password: String) {
        val head = ByteArray(44); var read = 0
        while (read < 44) { val n = input.read(head, read, 44 - read)
            require(n > 0) { "No es un archivo cifrado WDF2" }; read += n }
        require(isWdf2(head)) { "No es un archivo cifrado WDF2" }
        fun u32(o: Int) = ((head[o].toLong() and 255) shl 24) or
            ((head[o+1].toLong() and 255) shl 16) or ((head[o+2].toLong() and 255) shl 8) or
            (head[o+3].toLong() and 255)
        val chunk = u32(28).toInt()
        var plainSize = (u32(32) shl 32) or u32(36)
        val salt = head.copyOfRange(4, 20); val prefix = head.copyOfRange(20, 28)
        val k = key(password, salt)
        var i = 0L; var left = plainSize
        while (left > 0) {
            val len = minOf(chunk.toLong(), left).toInt()
            val buf = ByteArray(len + 16); var r = 0
            while (r < buf.size) { val n = input.read(buf, r, buf.size - r)
                require(n > 0) { "Archivo WDF2 truncado" }; r += n }
            val nonce = ByteArray(12); prefix.copyInto(nonce)
            for (j in 0..3) nonce[8+j] = (i ushr (24 - 8*j)).toByte()
            val aad = ByteArray(AAD2.size + 44 + 12)
            AAD2.copyInto(aad); head.copyInto(aad, AAD2.size)
            for (j in 0..7) aad[AAD2.size+44+j] = (i ushr (56 - 8*j)).toByte()
            for (j in 0..3) aad[AAD2.size+52+j] = (len.toLong() ushr (24 - 8*j)).toByte()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, nonce)); c.updateAAD(aad)
            out.write(c.doFinal(buf)); left -= len; i++
        }
        out.flush()
    }

    // Descifra wdcat.bin y wdcat.json: ambos van cifrados en Telegram
    // (cabecera WDCAT + WDF1, o WDF1 directo). Compatibilidad hacia
    // atrás: un wdcat.json antiguo en claro (empieza por '{') se lee igual.
    fun wdcatDecodeFile(file: File, password: String,
                        password2: String = ""): String {
        val head = ByteArray(8)
        file.inputStream().buffered().use { input ->
            var read = 0
            while (read < 8) {
                val n = input.read(head, read, 8 - read)
                if (n < 0) break; read += n
            }
        }
        val isPlainJson = head.any { it == '{'.code.toByte() } &&
            head.takeWhile { it == ' '.code.toByte() || it == '\n'.code.toByte() ||
                it == '\r'.code.toByte() || it == '\t'.code.toByte() }
                .size < 8 && head[head.indexOfFirst {
                    it != ' '.code.toByte() && it != '\n'.code.toByte() &&
                    it != '\r'.code.toByte() && it != '\t'.code.toByte() }] ==
                '{'.code.toByte()
        if (isPlainJson) return file.readText(Charsets.UTF_8)
        file.inputStream().buffered().use { input ->
            if (String(head, 0, 5) == "WDCAT") {
                var skipped = 0
                while (skipped < 8) {
                    val n = input.skip((8 - skipped).toLong()).toInt()
                    require(n > 0) { "No es wdcat cifrado" }; skipped += n
                }
            } else require(isWdf1(head) || isWdfd(head)) { "No es wdcat cifrado" }
            // WDCAT versión 2 = doble cifrado WDFD; versión 1 = WDF1.
            val double = (String(head, 0, 5) == "WDCAT" && head[5].toInt() >= 2) ||
                isWdfd(head)
            val plain: InputStream = if (double) {
                require(password2.isNotEmpty()) {
                    "Este wdcat lleva doble cifrado: pon la segunda " +
                    "contraseña en Ajustes" }
                val skip = if (isWdfd(head)) 4 else 0
                if (skip > 0) {
                    var skipped = 0
                    while (skipped < skip) {
                        val n = input.skip((skip - skipped).toLong()).toInt()
                        require(n > 0) { "No es wdcat cifrado" }; skipped += n
                    }
                }
                Decrypt1InputStream(Decrypt1InputStream(input, password2), password)
            } else Decrypt1InputStream(input, password)
            val out = StringBuilder()
            val reader = plain.bufferedReader(Charsets.UTF_8)
            val buf = CharArray(16384)
            while (true) {
                val n = reader.read(buf); if (n < 0) break
                out.append(buf, 0, n)
            }
            return out.toString()
        }
    }
}
