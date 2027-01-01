package com.sj1873828.cloudtel

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

// Reproductor propio (Ángel, 2027-01-01): sirve el archivo al
// reproductor trozo a trozo, descargando y descifrando cada
// trozo (WDF1, WDFD doble, WDF2 o claro) solo cuando hace
// falta. Buscar salta al trozo que contiene esa posición.
class CloudtelDataSource(private val ctx: Context, private val node: Node) :
    BaseDataSource(true) {
    private var uri: Uri? = null
    private var remaining = 0L
    private var partIndex = -1
    private var raf: RandomAccessFile? = null
    private val cache = mutableMapOf<Int, File>()
    private val parts = node.parts.sortedBy { it.index }
    private fun partSize(p: Part): Long =
        if (p.size > 0) p.size else if (parts.size == 1) node.size else p.remoteSize

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val total = if (node.size > 0) node.size
            else parts.sumOf { partSize(it) }
        var pos = dataSpec.position
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong())
            total - pos else dataSpec.length
        if (remaining < 0) remaining = 0
        var acc = 0L
        partIndex = parts.lastIndex
        var offsetInPart = 0L
        for ((i, p) in parts.withIndex()) {
            val sz = partSize(p)
            if (pos < acc + sz || i == parts.lastIndex) {
                partIndex = i; offsetInPart = pos - acc; break
            }
            acc += sz
        }
        if (parts.isNotEmpty()) openPart(partIndex, offsetInPart)
        transferStarted(dataSpec)
        return remaining
    }

    private fun openPart(i: Int, offset: Long) {
        raf?.close(); raf = null
        val file = cache.getOrPut(i) {
            val out = File(File(ctx.cacheDir, "play").apply { mkdirs() },
                "${node.id}-$i.tmp")
            try { Service.decryptPartToFile(ctx, node, parts[i], out) }
            catch (e: Exception) { throw IOException(e.message, e) }
            out
        }
        raf = RandomAccessFile(file, "r").apply { seek(offset) }
    }

    @Throws(IOException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        var cur = raf ?: return C.RESULT_END_OF_INPUT
        var n = cur.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
        if (n < 0) {
            if (partIndex >= parts.lastIndex) return C.RESULT_END_OF_INPUT
            partIndex++
            openPart(partIndex, 0)
            cur = raf ?: return C.RESULT_END_OF_INPUT
            n = cur.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
            if (n < 0) return C.RESULT_END_OF_INPUT
        }
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try { raf?.close() } catch (e: Exception) { }
        raf = null
        cache.values.forEach { try { it.delete() } catch (e: Exception) { } }
        cache.clear()
        if (remaining >= 0) transferEnded()
    }
}

class CloudtelDataSourceFactory(private val ctx: Context, private val node: Node) :
    DataSource.Factory {
    override fun createDataSource(): DataSource =
        CloudtelDataSource(ctx.applicationContext, node)
}
