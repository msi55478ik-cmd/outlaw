package com.jarves.mh.runtime.acp

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * [AcpTransport] over the app's native process: the agent's stdin is [stdin]; its stdout (merged with stderr by the
 * launcher) grows in [outputFile], read here by offset. End of stream = the process is dead and the file is read.
 */
class AcpFileTailTransport(
    private val outputFile: File,
    private val stdin: OutputStream,
    private val isAlive: () -> Boolean,
    private val pollMs: Long = 20L,
    private val maxLineBytes: Int = 8 * 1024 * 1024,
) : AcpTransport {
    private var offset = 0L
    private val line = ByteArrayOutputStream()
    private val buffer = ByteArray(64 * 1024)
    private var bufferLength = 0
    private var bufferPos = 0
    @Volatile private var closed = false

    /** v2k: while the agent sits warm between two messages, its stdout is polled this slowly (null = [pollMs]). */
    @Volatile var idlePollMs: Long? = null

    override fun readLine(): String? {
        while (!closed) {
            while (bufferPos < bufferLength) {
                val b = buffer[bufferPos++]
                if (b == '\n'.code.toByte()) {
                    val text = line.toString(Charsets.UTF_8.name())
                    line.reset()
                    return text
                }
                if (line.size() < maxLineBytes) line.write(b.toInt())
            }
            val length = outputFile.length()
            if (length > offset) {
                bufferLength = RandomAccessFile(outputFile, "r").use { f ->
                    f.seek(offset)
                    f.read(buffer, 0, minOf(buffer.size.toLong(), length - offset).toInt())
                }.coerceAtLeast(0)
                bufferPos = 0
                offset += bufferLength
                continue
            }
            if (!isAlive() && outputFile.length() <= offset) {
                if (line.size() > 0) {
                    val text = line.toString(Charsets.UTF_8.name())
                    line.reset()
                    return text
                }
                return null
            }
            Thread.sleep(idlePollMs ?: pollMs)
        }
        return null
    }

    override fun writeLine(line: String) {
        stdin.write((line + "\n").toByteArray(Charsets.UTF_8))
        stdin.flush()
    }

    override fun close() {
        closed = true
        runCatching { stdin.close() }
    }
}
