package com.movime.hub.data.anime

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared IPv4-only OkHttp Media3 DataSource used by [AnimeDownloadService] & [DownloadManager].
 * Shares [AnimeStreamResolver.ipv4StreamHttpClient] so IP-bound anime CDN stream tokens and
 * DoH-resolved hosts download reliably on Indian 5G networks, with automatic 403/401 header
 * profile fallback across manifests and HLS segments.
 */
@OptIn(UnstableApi::class)
class AnimeIpv4DownloadDataSource(
    private val client: OkHttpClient = AnimeStreamResolver.ipv4DownloadHttpClient
) : BaseDataSource(/* isNetwork = */ true) {

    class Factory(
        private val client: OkHttpClient = AnimeStreamResolver.ipv4DownloadHttpClient
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = AnimeIpv4DownloadDataSource(client)
    }

    companion object {
        private val urlHeadersRegistry = ConcurrentHashMap<String, Map<String, String>>()
        private val hostHeadersRegistry = ConcurrentHashMap<String, Map<String, String>>()

        fun registerHeaders(streamUrl: String, headers: Map<String, String>) {
            if (streamUrl.isBlank() || headers.isEmpty()) return
            val clean = headers.filterKeys { it.isNotBlank() }.filterValues { it.isNotBlank() }
            if (clean.isEmpty()) return
            urlHeadersRegistry[streamUrl] = clean
            val host = runCatching { Uri.parse(streamUrl).host?.lowercase(Locale.US).orEmpty() }.getOrDefault("")
            if (host.isNotBlank()) {
                hostHeadersRegistry[host] = clean
            }
        }

        fun resolveHeadersForUrl(targetUrl: String): Map<String, String> {
            urlHeadersRegistry[targetUrl]?.let { return it }
            val host = runCatching { Uri.parse(targetUrl).host?.lowercase(Locale.US).orEmpty() }.getOrDefault("")
            if (host.isNotBlank()) {
                hostHeadersRegistry[host]?.let { return it }
            }
            return emptyMap()
        }
    }

    private var dataSpec: DataSpec? = null
    private var response: Response? = null
    private var inputStream: InputStream? = null
    private var currentUri: Uri? = null
    private var responseHeadersMap: Map<String, List<String>> = emptyMap()
    private var opened = false
    private var bytesToRead = 0L
    private var bytesRead = 0L

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        this.bytesRead = 0L
        this.bytesToRead = 0L
        transferInitializing(dataSpec)

        val targetUrl = dataSpec.uri.toString()
        val storedHeaders = resolveHeadersForUrl(targetUrl)
        val selfOrigin = runCatching {
            val u = Uri.parse(targetUrl)
            if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) "${u.scheme}://${u.host}" else ""
        }.getOrDefault("")
        val selfReferer = if (selfOrigin.isNotBlank()) "$selfOrigin/" else ""

        val rangeValue = if (dataSpec.position > 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) {
            val end = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                (dataSpec.position + dataSpec.length - 1).toString()
            } else ""
            "bytes=${dataSpec.position}-$end"
        } else null

        val baseMerged = LinkedHashMap<String, String>().apply {
            put("User-Agent", AnimeStreamResolver.MOBILE_USER_AGENT)
            put("Accept", "*/*")
            put("Accept-Language", "en-US,en;q=0.9")
            putAll(storedHeaders)
            putAll(dataSpec.httpRequestHeaders)
        }

        val profiles = buildList {
            add(LinkedHashMap(baseMerged))
            if (baseMerged.containsKey("Cookie")) {
                add(LinkedHashMap(baseMerged).apply { remove("Cookie") })
            }
            if (baseMerged.containsKey("Origin")) {
                add(
                    LinkedHashMap(baseMerged).apply {
                        remove("Origin")
                        remove("Sec-Fetch-Dest")
                        remove("Sec-Fetch-Mode")
                        remove("Sec-Fetch-Site")
                    }
                )
            }
            if (selfReferer.isNotBlank() && baseMerged["Referer"] != selfReferer) {
                add(
                    LinkedHashMap(baseMerged).apply {
                        put("Referer", selfReferer)
                        put("Origin", selfOrigin)
                    }
                )
            }
            if (baseMerged.containsKey("Referer") || baseMerged.containsKey("Origin")) {
                add(
                    LinkedHashMap(baseMerged).apply {
                        remove("Referer")
                        remove("Origin")
                        remove("Cookie")
                    }
                )
            }
        }

        var lastResponse: Response? = null
        for ((idx, profileHeaders) in profiles.withIndex()) {
            try {
                val reqBuilder = Request.Builder().url(targetUrl).get()
                for ((k, v) in profileHeaders) {
                    if (v.isNotBlank()) reqBuilder.header(k, v)
                }
                if (rangeValue != null) {
                    reqBuilder.header("Range", rangeValue)
                }
                val resp = client.newCall(reqBuilder.build()).execute()
                if ((resp.code == 403 || resp.code == 401 || resp.code == 428 || resp.code == 429) && idx < profiles.lastIndex) {
                    resp.close()
                    continue
                }
                lastResponse = resp
                break
            } catch (e: IOException) {
                if (idx == 0) {
                    runCatching { AnimeStreamResolver.refreshHostViaDoh(targetUrl) }
                }
                if (idx == profiles.lastIndex) {
                    throw HttpDataSource.HttpDataSourceException.createForIOException(
                        e,
                        dataSpec,
                        HttpDataSource.HttpDataSourceException.TYPE_OPEN
                    )
                }
            }
        }

        val resp = lastResponse ?: throw HttpDataSource.HttpDataSourceException(
            "Empty download response for $targetUrl",
            dataSpec,
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            HttpDataSource.HttpDataSourceException.TYPE_OPEN
        )

        val responseCode = resp.code
        responseHeadersMap = resp.headers.toMultimap()
        if (responseCode < 200 || responseCode > 299) {
            val msg = resp.message
            resp.close()
            throw HttpDataSource.InvalidResponseCodeException(
                responseCode,
                msg,
                null,
                responseHeadersMap,
                dataSpec,
                ByteArray(0)
            )
        }

        val body = resp.body ?: run {
            resp.close()
            throw HttpDataSource.HttpDataSourceException(
                "Empty response body for $targetUrl",
                dataSpec,
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN
            )
        }

        response = resp
        currentUri = Uri.parse(resp.request.url.toString())
        inputStream = body.byteStream()

        val contentLength = body.contentLength()
        bytesToRead = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else if (contentLength != -1L) {
            contentLength
        } else {
            C.LENGTH_UNSET.toLong()
        }

        opened = true
        transferStarted(dataSpec)
        return bytesToRead
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val stream = inputStream ?: return C.RESULT_END_OF_INPUT
        if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            val remaining = bytesToRead - bytesRead
            if (remaining == 0L) return C.RESULT_END_OF_INPUT
            val toRead = minOf(length.toLong(), remaining).toInt()
            val readCount = try {
                stream.read(buffer, offset, toRead)
            } catch (e: IOException) {
                throw HttpDataSource.HttpDataSourceException.createForIOException(
                    e,
                    dataSpec!!,
                    HttpDataSource.HttpDataSourceException.TYPE_READ
                )
            }
            if (readCount == -1) return C.RESULT_END_OF_INPUT
            bytesRead += readCount
            bytesTransferred(readCount)
            return readCount
        }
        val readCount = try {
            stream.read(buffer, offset, length)
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                dataSpec!!,
                HttpDataSource.HttpDataSourceException.TYPE_READ
            )
        }
        if (readCount == -1) return C.RESULT_END_OF_INPUT
        bytesRead += readCount
        bytesTransferred(readCount)
        return readCount
    }

    override fun getUri(): Uri? = currentUri ?: dataSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = responseHeadersMap

    override fun close() {
        runCatching { inputStream?.close() }
        runCatching { response?.close() }
        inputStream = null
        response = null
        currentUri = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }
}
