package com.faznet.tv.player

import com.faznet.tv.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap

enum class StreamType { HLS, DASH, PROGRESSIVE, RTSP }

/**
 * Works out a stream's container before playback, so extension-less IPTV URLs open on the first try
 * instead of failing as TS and being retried as HLS.
 */
object StreamProbe {
    private val cache = ConcurrentHashMap<String, StreamType>()
    /** Set by FaznetApp: detected types are kept across restarts, so a channel is probed only once ever. */
    @Volatile var app: android.content.Context? = null

    private fun stored(url: String): StreamType? = app?.let { c ->
        com.faznet.tv.data.ChannelMemory.get(c, url)?.type?.let { t -> runCatching { StreamType.valueOf(t) }.getOrNull() }
    }
    private val XTREAM_LIVE = Regex("""^[a-z]+://[^/]+(/live)?/[^/]+/[^/]+/\d+$""")

    fun guess(url: String): StreamType? {
        val lower = url.lowercase()
        val path = lower.substringBefore('?').substringBefore('#')
        return when {
            path.endsWith(".m3u8") || path.endsWith(".m3u") || path.contains("/hls/") -> StreamType.HLS
            lower.contains(".m3u8") || lower.contains("type=m3u8") || lower.contains("output=m3u8") -> StreamType.HLS
            path.endsWith(".mpd") -> StreamType.DASH
            path.endsWith(".ts") || path.endsWith(".mp4") || path.endsWith(".mkv") || path.endsWith(".avi") ||
                path.endsWith(".mp3") || path.endsWith(".aac") || path.endsWith(".flv") || path.endsWith(".mov") ||
                lower.contains("output=ts") -> StreamType.PROGRESSIVE
            lower.startsWith("rtsp") -> StreamType.RTSP
            // rtmp:// goes through RtmpDataSource (picked by DefaultDataSource), udp:// through UdpDataSource: both carry
            // a plain stream.
            lower.startsWith("rtmp") || lower.startsWith("udp") -> StreamType.PROGRESSIVE
            // Xtream Codes live URLs: http://host/[live/]user/pass/12345 — MPEG-TS by default.
            // Never probe these: many panels allow a single connection and cut the stream if a second one appears.
            XTREAM_LIVE.containsMatchIn(path) -> StreamType.PROGRESSIVE
            else -> null
        }
    }

    suspend fun detect(url: String, userAgent: String, referer: String?): StreamType {
        val guessed = guess(url)
        if (guessed != null && guessed != StreamType.PROGRESSIVE) return guessed
        // An address that looks like a plain stream but played as HLS before (LivePlayback found out): what was learnt
        // wins over the look, or every opening would fail once first.
        cache[url]?.let { return it }
        stored(url)?.let { cache[url] = it; return it }
        if (guessed != null) return guessed
        val type = withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(url)
                    .header("User-Agent", userAgent)
                    .apply { if (referer != null) header("Referer", referer) }
                    .build()
                Http.probe.newCall(req).execute().use { resp ->
                    guess(resp.request.url.toString())?.let { return@use it }
                    val ct = (resp.header("Content-Type") ?: "").lowercase()
                    val head = ByteArray(512)
                    var n = 0
                    resp.body.byteStream().let { s ->
                        while (n < head.size) {
                            val r = s.read(head, n, head.size - n)
                            if (r <= 0) break
                            n += r
                        }
                    }
                    val text = String(head, 0, n, Charsets.ISO_8859_1)
                    when {
                        ct.contains("mpegurl") || text.trimStart().startsWith("#EXTM3U") -> StreamType.HLS
                        ct.contains("dash+xml") || text.contains("<MPD") -> StreamType.DASH
                        else -> StreamType.PROGRESSIVE
                    }
                }
            } catch (e: Exception) {
                null
            }
        }
        return if (type != null) {
            remember(url, type)
            type
        } else {
            StreamType.PROGRESSIVE
        }
    }

    fun remember(url: String, type: StreamType) {
        cache[url] = type
        app?.let { com.faznet.tv.data.ChannelMemory.rememberType(it, url, type.name) }
    }

    /** What was remembered for [url] is not true any more: it is worked out again at the next opening. */
    fun forget(url: String) {
        cache.remove(url)
        app?.let { com.faznet.tv.data.ChannelMemory.rememberType(it, url, null) }
    }
}
