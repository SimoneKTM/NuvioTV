package com.nuvio.tv.core.network

import java.net.URI
import java.net.URLEncoder
import java.util.Locale

data class EasyProxyConfig(
    val enabled: Boolean = false,
    val baseUrl: String = DEFAULT_BASE_URL,
    val password: String = ""
) {
    companion object {
        const val DEFAULT_BASE_URL = "http://10.0.2.2:7860"
    }
}

data class EasyProxyRewriteResult(
    val url: String,
    val headers: Map<String, String>,
    val rewritten: Boolean,
    val endpoint: String? = null
)

/**
 * Pure URL/header rewriter for EasyProxy.
 *
 * When enabled, media URLs are routed through the host EasyProxy server:
 * - HLS manifests -> /proxy/hls/manifest.m3u8?d=...
 * - DASH manifests -> /proxy/mpd/manifest.mpd?d=... (native MPD)
 * - Direct video files -> /proxy/stream?d=...
 * - Embedded/extractor URLs -> /extractor/video?d=...&redirect_stream=true
 *
 * Upstream headers are forwarded as h_<Name>=<Value> query parameters and removed
 * from the headers handed to the player. The rewriter is idempotent: URLs already
 * pointing at the EasyProxy server or at local hosts are returned untouched.
 */
object EasyProxyUrlRewriter {
    private val HLS_EXTENSIONS = setOf("m3u8", "m3u")
    private val MPD_EXTENSIONS = setOf("mpd")
    private val DIRECT_VIDEO_EXTENSIONS = setOf(
        "mp4", "m4v", "mkv", "avi", "mov", "flv", "wmv", "webm",
        "ts", "m2ts", "mts", "mpg", "mpeg", "3gp", "ogv", "vob"
    )
    private val LOCAL_HOSTS = setOf(
        "localhost", "::1", "0.0.0.0", "10.0.2.2", "10.0.3.2"
    )

    fun normalizeBaseUrl(raw: String?): String? {
        var value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (!value.contains("://")) {
            value = "http://$value"
        }
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val bracketlessHost = host.trim('[', ']').lowercase(Locale.US)
        val hostForUrl = if (bracketlessHost.contains(':')) "[$bracketlessHost]" else bracketlessHost
        val port = uri.port
        val appendPort = port > 0 &&
            !((scheme == "http" && port == 80) || (scheme == "https" && port == 443))
        val path = uri.rawPath.orEmpty().trimEnd('/')
        return buildString {
            append(scheme)
            append("://")
            append(hostForUrl)
            if (appendPort) {
                append(':')
                append(port)
            }
            append(path)
        }
    }

    fun rewrite(
        url: String,
        headers: Map<String, String> = emptyMap(),
        config: EasyProxyConfig = EasyProxyConfig()
    ): EasyProxyRewriteResult {
        val original = EasyProxyRewriteResult(
            url = url,
            headers = headers,
            rewritten = false
        )
        if (!config.enabled) return original

        val rawUrl = url.trim()
        if (rawUrl.isEmpty()) return original
        val normalizedBase = normalizeBaseUrl(config.baseUrl) ?: return original
        val baseUri = runCatching { URI(normalizedBase) }.getOrNull() ?: return original
        val target = runCatching { URI(rawUrl) }.getOrNull()
            ?: runCatching { URI(rawUrl.replace(" ", "%20")) }.getOrNull()
            ?: return original

        val targetScheme = target.scheme?.lowercase(Locale.US) ?: return original
        if (targetScheme != "http" && targetScheme != "https") return original
        val rawTargetHost = target.host?.trim()?.takeIf { it.isNotBlank() } ?: return original
        val targetHost = rawTargetHost.trim('[', ']').lowercase(Locale.US)
        if (isLocalHost(targetHost)) return original

        val baseHost = (baseUri.host ?: return original).trim('[', ']').lowercase(Locale.US)
        val basePort = effectivePort(baseUri)
        val targetPort = effectivePort(target)

        // Never wrap a URL that already points at the EasyProxy host:port
        // (including previously rewritten /proxy/* or /extractor/* URLs).
        if (targetHost == baseHost && targetPort == basePort) {
            return original
        }

        val targetPath = target.path.orEmpty()
        val pathLower = targetPath.lowercase(Locale.US)
        val fileName = pathLower.substringAfterLast('/')
        val extension = if (fileName.contains('.')) fileName.substringAfterLast('.') else ""

        val endpoint = when {
            extension in HLS_EXTENSIONS -> "/proxy/hls/manifest.m3u8"
            extension in MPD_EXTENSIONS -> "/proxy/mpd/manifest.mpd"
            extension in DIRECT_VIDEO_EXTENSIONS -> "/proxy/stream"
            else -> "/extractor/video"
        }

        val params = ArrayList<Pair<String, String>>()
        params += "d" to rawUrl
        headers.forEach { (rawKey, rawValue) ->
            val key = rawKey.trim()
            val value = rawValue.trim()
            if (key.isEmpty() || value.isEmpty()) return@forEach
            if (key.equals("Range", ignoreCase = true)) return@forEach
            params += "h_$key" to value
        }
        val password = config.password.trim()
        if (password.isNotEmpty()) {
            params += "api_password" to password
        }
        if (endpoint == "/extractor/video") {
            params += "redirect_stream" to "true"
        }

        val query = params.joinToString("&") { (key, value) ->
            "${encodeQueryComponent(key)}=${encodeQueryComponent(value)}"
        }
        val rewrittenUrl = "${normalizedBase.trimEnd('/')}$endpoint?$query"
        return EasyProxyRewriteResult(
            url = rewrittenUrl,
            headers = emptyMap(),
            rewritten = true,
            endpoint = endpoint
        )
    }

    private fun isLocalHost(host: String): Boolean {
        return host in LOCAL_HOSTS || host.startsWith("127.")
    }

    private fun effectivePort(uri: URI): Int {
        if (uri.port > 0) return uri.port
        return if (uri.scheme.equals("https", ignoreCase = true)) 443 else 80
    }

    private fun encodeQueryComponent(value: String): String {
        return URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
