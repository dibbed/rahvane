package io.rahvane.app

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import org.json.JSONObject

private const val DOWNLOAD_LIMIT = 64_000_000L

internal fun validatePackUrl(raw: String): String {
    val uri = URI(raw.trim())
    require(uri.scheme == "https" && !uri.host.isNullOrBlank() &&
        uri.userInfo == null && uri.query == null && uri.fragment == null &&
        uri.port in listOf(-1, 443) && !uri.path.isNullOrBlank() && uri.path != "/")
    require(raw.length <= 2048)
    return uri.toASCIIString()
}

private fun strongTag(tag: String?): String? =
    tag?.takeIf { it.length in 2..256 && it.first() == '"' && it.last() == '"' &&
        it.drop(1).dropLast(1).all { c -> c.code in 33..126 && c != '"' } }

internal class PackResponse(
    val status: Int, val etag: String?, val length: Long, val range: String?,
    val body: InputStream, private val disconnect: () -> Unit,
) : Closeable {
    override fun close() { try { body.close() } finally { disconnect() } }
}

private val releasePath = Regex("/dibbed/rahvane/releases/download/[a-zA-Z0-9._-]+/[a-zA-Z0-9._-]+")

internal fun releaseRedirect(source: URI, location: String): URI {
    require(source.host == "github.com" && releasePath.matches(source.path))
    require(location.length <= 8192)
    val target = URI(location)
    require(target.scheme == "https" && target.host == "release-assets.githubusercontent.com" &&
        target.port in listOf(-1, 443) && target.userInfo == null && target.fragment == null &&
        target.path?.startsWith("/github-production-release-asset") == true)
    return target
}

internal fun openPackResponse(url: String, offset: Long, tag: String?): PackResponse =
    openPackResponse(url, offset, tag) { uri -> uri.toURL().openConnection() as HttpURLConnection }

internal fun openPackResponse(
    url: String, offset: Long, tag: String?,
    connect: (URI) -> HttpURLConnection,
): PackResponse {
    val source = URI(validatePackUrl(url))
    var target = source
    repeat(2) { hop ->
        val connection = connect(target)
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (offset > 0) {
                connection.setRequestProperty("Range", "bytes=$offset-")
                connection.setRequestProperty("If-Range", requireNotNull(tag))
            }
            val status = connection.responseCode
            if (status in listOf(301, 302, 307, 308)) {
                require(hop == 0)
                target = releaseRedirect(source, requireNotNull(connection.getHeaderField("Location")))
                connection.disconnect()
            } else {
                require(status == 200 || status == 206) { "Map server response not supported" }
                require(connection.contentEncoding in listOf(null, "identity"))
                return PackResponse(status, connection.getHeaderField("ETag"), connection.contentLengthLong,
                    connection.getHeaderField("Content-Range"), connection.inputStream) { connection.disconnect() }
            }
        } catch (error: Exception) {
            connection.disconnect()
            throw error
        }
    }
    error("Map server redirect limit")

}

internal data class DownloadResult(val complete: Boolean, val bytes: Long)

/** A bounded, explicitly initiated transfer. Only a verified archive may be installed. */
internal class PackDownload(private val root: File, private val available: () -> Long = { root.parentFile?.usableSpace ?: 0L }) {
    companion object { private val lock = Any() }
    private val part = root.resolve("download.part")
    private val meta = root.resolve("download.json")

    private fun discard() {
        check(!part.exists() || part.delete())
        check(!meta.exists() || meta.delete())
    }

    fun clear() = synchronized(lock) { discard() }

    fun fetch(
        rawUrl: String, paused: () -> Boolean, progress: (Long) -> Unit,
        open: (String, Long, String?) -> PackResponse = ::openPackResponse,
        install: (File) -> Unit,
    ): DownloadResult = synchronized(lock) {
        val url = validatePackUrl(rawUrl)
        require(available() >= DOWNLOAD_LIMIT + 4_000_000L) { "Insufficient transfer storage" }
        require(root.isDirectory || root.mkdirs())
        val saved = runCatching {
            JSONObject(boundedRead(meta.inputStream(), 4096))
        }.getOrNull()
        val tag = saved?.takeIf { it.optString("url") == url }?.optString("etag")?.let(::strongTag)
        val total = saved?.optLong("total", -1L) ?: -1L
        val offset = part.length().takeIf { tag != null && total in 1..DOWNLOAD_LIMIT && it in 1 until total } ?: 0L
        if (offset == 0L) discard()
        try {
            open(url, offset, if (offset > 0) tag else null).use { response ->
                require(response.length in 1..DOWNLOAD_LIMIT)
                val responseTag = strongTag(response.etag)
                val append = response.status == 206
                val expectedTotal = if (append) {
                    require(offset > 0 && responseTag == tag && response.length == total - offset)
                    require(response.range == "bytes $offset-${total - 1}/$total")
                    total
                } else {
                    require(response.status == 200 && response.range == null)
                    discard()
                    response.length
                }
                if (responseTag != null) {
                    meta.writeText(JSONObject().put("url", url).put("etag", responseTag)
                        .put("total", expectedTotal).toString())
                }
                var count = if (append) offset else 0L
                progress(count)
                val deadline = System.nanoTime() + 300_000_000_000L
                java.io.FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(8192)
                    while (count < expectedTotal && !paused()) {
                        if (System.nanoTime() - deadline >= 0) throw IOException("Map transfer deadline")
                        val read = response.body.read(buffer, 0, minOf(buffer.size.toLong(), expectedTotal - count).toInt())
                        if (read < 0) throw IOException("Incomplete map transfer")
                        if (read == 0) continue
                        count += read
                        output.write(buffer, 0, read)
                        progress(count)
                    }
                    output.fd.sync()
                }
                if (count < expectedTotal) {
                    if (responseTag == null) discard()
                    return@synchronized DownloadResult(false, count)
                }
                // Do not keep a finished file if verification/installation fails.
                try { install(part) } finally { discard() }
                DownloadResult(true, count)
            }
        } catch (error: IllegalArgumentException) {
            discard()
            throw error
        } catch (error: IOException) {
            if (!meta.isFile) discard()
            throw error
        }
    }
}
