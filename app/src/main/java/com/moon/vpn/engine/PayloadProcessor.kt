package com.moon.vpn.engine

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

data class PayloadChunk(
    val data: ByteArray,
    val delayAfterMs: Long = 0L
)

object PayloadProcessor {

    private val SPLIT_REGEX = Regex("""\[(delay_split|instant_split|split)]""", RegexOption.IGNORE_CASE)

    fun expandPayloadTemplate(
        template: String,
        targetHost: String,
        targetPort: Int,
        sniHost: String,
        wsPath: String,
        wsHost: String
    ): String {
        val cleanPath = if (wsPath.startsWith("/")) wsPath else "/$wsPath"
        val effectiveWsHost = wsHost.ifBlank { sniHost.ifBlank { targetHost } }
        val effectiveHost = targetHost.ifBlank { sniHost }
        val rawUpgrade = "GET $cleanPath HTTP/1.1\r\nHost: $effectiveWsHost\r\n"

        var expanded = template
            .replace("[crlf]", "\r\n", ignoreCase = true)
            .replace("[cr]", "\r", ignoreCase = true)
            .replace("[lf]", "\n", ignoreCase = true)
            .replace("[host_port]", "$effectiveHost:$targetPort", ignoreCase = true)
            .replace("[host]", effectiveHost, ignoreCase = true)
            .replace("[port]", targetPort.toString(), ignoreCase = true)
            .replace("[sni]", sniHost.ifBlank { effectiveHost }, ignoreCase = true)
            .replace("[protocol]", "HTTP/1.1", ignoreCase = true)
            .replace("[ua]", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36", ignoreCase = true)
            .replace("[real_raw]", rawUpgrade, ignoreCase = true)
            .replace("[raw]", rawUpgrade, ignoreCase = true)

        // Normalize bare LF into CRLF for valid HTTP framing
        val normalized = StringBuilder(expanded.length + 8)
        for (i in expanded.indices) {
            val ch = expanded[i]
            if (ch == '\n' && (i == 0 || expanded[i - 1] != '\r')) {
                normalized.append("\r\n")
            } else {
                normalized.append(ch)
            }
        }
        expanded = normalized.toString()

        if (expanded.isNotBlank() && !expanded.endsWith("\r\n\r\n")) {
            expanded = if (expanded.endsWith("\r\n")) {
                "$expanded\r\n"
            } else {
                "$expanded\r\n\r\n"
            }
        }
        return expanded
    }

    fun buildPayloadChunks(
        template: String,
        targetHost: String,
        targetPort: Int,
        sniHost: String,
        wsPath: String,
        wsHost: String
    ): List<PayloadChunk> {
        val expanded = expandPayloadTemplate(
            template = template,
            targetHost = targetHost,
            targetPort = targetPort,
            sniHost = sniHost,
            wsPath = wsPath,
            wsHost = wsHost
        )
        if (expanded.isEmpty()) return emptyList()

        val matches = SPLIT_REGEX.findAll(expanded).toList()
        if (matches.isEmpty()) {
            return listOf(PayloadChunk(expanded.toByteArray(Charsets.US_ASCII)))
        }

        val chunks = mutableListOf<PayloadChunk>()
        var cursor = 0
        for (match in matches) {
            val part = expanded.substring(cursor, match.range.first)
            val delayMs = if (match.groupValues[1].equals("delay_split", ignoreCase = true)) 40L else 5L
            if (part.isNotEmpty()) {
                chunks.add(PayloadChunk(part.toByteArray(Charsets.US_ASCII), delayAfterMs = delayMs))
            }
            cursor = match.range.last + 1
        }
        if (cursor < expanded.length) {
            val tail = expanded.substring(cursor)
            if (tail.isNotEmpty()) {
                chunks.add(PayloadChunk(tail.toByteArray(Charsets.US_ASCII)))
            }
        }
        return chunks
    }

    fun writePayloadChunks(output: OutputStream, chunks: List<PayloadChunk>) {
        for (chunk in chunks) {
            if (chunk.data.isNotEmpty()) {
                output.write(chunk.data)
                output.flush()
            }
            if (chunk.delayAfterMs > 0L) {
                runCatching { Thread.sleep(chunk.delayAfterMs) }
            }
        }
    }

    /**
     * Reads an HTTP response header byte-by-byte directly from the underlying stream
     * so no trailing TLS ServerHello bytes are over-read into an intermediate buffer.
     */
    fun readRawHttpHeaderExact(input: InputStream, maxBytes: Int = 16 * 1024): String {
        val out = ByteArrayOutputStream()
        var matchState = 0
        while (out.size() < maxBytes) {
            val b = input.read()
            if (b == -1) throw EOFException("Unexpected EOF waiting for HTTP proxy response")
            out.write(b)
            matchState = when {
                matchState == 0 && b == '\r'.code -> 1
                matchState == 1 && b == '\n'.code -> 2
                matchState == 2 && b == '\r'.code -> 3
                matchState == 3 && b == '\n'.code -> return out.toString(Charsets.US_ASCII.name())
                b == '\r'.code -> 1
                else -> 0
            }
        }
        throw IOException("HTTP proxy response header too large")
    }

    fun isHttpConnectSuccess(statusLine: String): Boolean {
        val parts = statusLine.trim().split(Regex("\\s+"))
        val code = parts.getOrNull(1)?.toIntOrNull() ?: return false
        return code in 200..299
    }

    fun isWebSocketUpgradeSuccess(statusLine: String): Boolean {
        return statusLine.contains("101")
    }
}
