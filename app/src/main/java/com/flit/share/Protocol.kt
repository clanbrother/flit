package com.flit.share

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket

/** One file on the wire. group is empty for a plain file, or "label|package" for an app part. */
data class Header(val name: String, val size: Long, val group: String)

class Outgoing(val header: Header, val open: () -> InputStream)

object Protocol {
    const val PORT = 47821
    private const val MAGIC = 0x464C4954 // "FLIT"
    private const val MAX_FILES = 2000
    private const val BUFFER = 1 shl 20

    fun send(
        socket: Socket,
        token: String,
        sender: String,
        items: List<Outgoing>,
        onProgress: (done: Long, total: Long) -> Unit,
    ) {
        val out = DataOutputStream(socket.getOutputStream())
        val input = DataInputStream(socket.getInputStream())
        out.writeInt(MAGIC)
        out.writeUTF(token)
        out.writeUTF(sender)
        out.writeInt(items.size)
        items.forEach {
            out.writeUTF(it.header.name)
            out.writeLong(it.header.size)
            out.writeUTF(it.header.group)
        }
        out.flush()
        if (!input.readBoolean()) throw IllegalStateException("The receiver declined")

        val total = items.sumOf { it.header.size }
        var done = 0L
        val buffer = ByteArray(BUFFER)
        for (item in items) {
            item.open().use { source ->
                var left = item.header.size
                while (left > 0) {
                    val n = source.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                    if (n < 0) throw EOFException("${item.header.name} changed while sending")
                    out.write(buffer, 0, n)
                    left -= n
                    done += n
                    onProgress(done, total)
                }
            }
        }
        out.flush()
        if (!input.readBoolean()) throw IllegalStateException("The receiver could not save the files")
    }

    fun receive(
        socket: Socket,
        token: String,
        accept: (sender: String, files: List<Header>) -> Boolean,
        sink: (index: Int, header: Header) -> OutputStream,
        onProgress: (done: Long, total: Long) -> Unit,
    ): List<Header> {
        val input = DataInputStream(BufferedInputStream(socket.getInputStream(), 1 shl 16))
        val out = DataOutputStream(socket.getOutputStream())
        require(input.readInt() == MAGIC) { "Not a Flit sender" }
        require(input.readUTF() == token) { "Wrong pairing token" }
        val sender = input.readUTF()
        val count = input.readInt()
        require(count in 1..MAX_FILES) { "Bad file count" }
        val files = List(count) {
            val name = safeName(input.readUTF())
            val size = input.readLong()
            require(size >= 0) { "Bad file size" }
            Header(name, size, input.readUTF())
        }
        val accepted = accept(sender, files)
        out.writeBoolean(accepted)
        out.flush()
        if (!accepted) throw IllegalStateException("Declined")

        val total = files.sumOf { it.size }
        var done = 0L
        val buffer = ByteArray(BUFFER)
        files.forEachIndexed { index, header ->
            sink(index, header).use { target ->
                var left = header.size
                while (left > 0) {
                    val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                    if (n < 0) throw EOFException("Connection lost")
                    target.write(buffer, 0, n)
                    left -= n
                    done += n
                    onProgress(done, total)
                }
            }
        }
        out.writeBoolean(true)
        out.flush()
        return files
    }

    /** Strips any path so a sender cannot write outside the target folder. */
    fun safeName(raw: String): String {
        val name = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        return if (name.isEmpty() || name == "." || name == "..") "file" else name.takeLast(120)
    }
}
