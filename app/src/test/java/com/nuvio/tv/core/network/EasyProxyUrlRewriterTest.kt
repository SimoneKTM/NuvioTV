package com.nuvio.tv.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EasyProxyUrlRewriterTest {

    private val enabledConfig = EasyProxyConfig(
        enabled = true,
        baseUrl = "http://10.0.2.2:7860"
    )

    @Test
    fun `disabled config leaves url and headers untouched`() {
        val headers = mapOf("Referer" to "https://example.com")
        val result = EasyProxyUrlRewriter.rewrite(
            url = "https://cdn.example.com/live/index.m3u8",
            headers = headers,
            config = EasyProxyConfig(enabled = false)
        )
        assertFalse(result.rewritten)
        assertEquals("https://cdn.example.com/live/index.m3u8", result.url)
        assertEquals(headers, result.headers)
        assertNull(result.endpoint)
    }

    @Test
    fun `hls url routes to hls manifest proxy`() {
        val result = EasyProxyUrlRewriter.rewrite(
            url = "https://cdn.example.com/live/master.m3u8?token=abc",
            config = enabledConfig
        )
        assertTrue(result.rewritten)
        assertEquals("/proxy/hls/manifest.m3u8", result.endpoint)
        assertTrue(result.url.startsWith("http://10.0.2.2:7860/proxy/hls/manifest.m3u8?d="))
        assertTrue(result.headers.isEmpty())
    }

    @Test
    fun `mpd url routes to native mpd proxy`() {
        val result = EasyProxyUrlRewriter.rewrite(
            url = "https://cdn.example.com/vod/manifest.mpd",
            config = enabledConfig
        )
        assertTrue(result.rewritten)
        assertEquals("/proxy/mpd/manifest.mpd", result.endpoint)
        assertTrue(result.url.startsWith("http://10.0.2.2:7860/proxy/mpd/manifest.mpd?d="))
    }

    @Test
    fun `direct video url routes to stream proxy`() {
        val result = EasyProxyUrlRewriter.rewrite(
            url = "https://cdn.example.com/movies/video.MP4",
            config = enabledConfig
        )
        assertTrue(result.rewritten)
        assertEquals("/proxy/stream", result.endpoint)
        assertTrue(result.url.startsWith("http://10.0.2.2:7860/proxy/stream?d="))
    }

    @Test
    fun `embed url routes to extractor with redirect_stream`() {
        val result = EasyProxyUrlRewriter.rewrite(
            url = "https://player.example.com/embed/abc123",
            config = enabledConfig
        )
        assertTrue(result.rewritten)
        assertEquals("/extractor/video", result.endpoint)
        assertTrue(result.url.startsWith("http://10.0.2.2:7860/extractor/video?d="))
        assertTrue(result.url.endsWith("&redirect_stream=true"))
    }

    @Test
    fun `query values are url encoded without plus signs`() {
        val result = EasyProxyUrlRewriter.rewrite(
            url = "https://cdn.example.com/a b/index.m3u8?x=1&y=2",
            headers = mapOf("Referer" to "https://site.example.com/a b"),
            config = enabledConfig
        )
        assertTrue(result.rewritten)
        assertFalse(result.url.contains("+"))
        assertFalse(result.url.contains(" "))
        assertTrue(result.url.contains("%3Fx%3D1%26y%3D2"))
        assertTrue(result.url.contains("h_Referer=https%3A%2F%2Fsite.example.com%2Fa%20b"))
    }

    @Test
    fun `headers become h_ query params and Range is skipped`() {
        val result = EasyProxyUrlRewriter.rewrite(
            url = "https://cdn.example.com/movie.mkv",
            headers = mapOf(
                "Referer" to "https://site.example.com",
                "User-Agent" to "TestAgent/1.0",
                "Range" to "bytes=0-",
                " " to "",
                "Empty" to "   "
            ),
            config = enabledConfig
        )
        assertTrue(result.rewritten)
        assertTrue(result.url.contains("h_Referer=https%3A%2F%2Fsite.example.com"))
        assertTrue(result.url.contains("h_User-Agent=TestAgent%2F1.0"))
        assertFalse(result.url.contains("Range"))
        assertFalse(result.url.contains("h_Empty"))
        assertTrue(result.headers.isEmpty())
    }

    @Test
    fun `api password is forwarded only when configured`() {
        val without = EasyProxyUrlRewriter.rewrite(
            url = "https://cdn.example.com/live/index.m3u8",
            config = enabledConfig
        )
        assertFalse(without.url.contains("api_password"))

        val with = EasyProxyUrlRewriter.rewrite(
            url = "https://cdn.example.com/live/index.m3u8",
            config = enabledConfig.copy(password = "s3cr3t&=")
        )
        assertTrue(with.url.contains("api_password=s3cr3t%26%3D"))
    }

    @Test
    fun `local hosts and already proxied urls are not rewritten`() {
        val urls = listOf(
            "http://localhost:8080/video.m3u8",
            "http://127.0.0.1:9000/video.m3u8",
            "http://127.1.2.3/video.mp4",
            "http://10.0.2.2:7860/proxy/stream?d=abc",
            "http://10.0.2.2:7860/extractor/video?d=abc",
            "http://10.0.2.2:9999/video.mp4",
            "http://[::1]:8080/video.m3u8",
            "http://0.0.0.0/video.m3u8"
        )
        urls.forEach { url ->
            val result = EasyProxyUrlRewriter.rewrite(
                url = url,
                headers = mapOf("X-Test" to "1"),
                config = enabledConfig
            )
            assertFalse("expected skip for $url", result.rewritten)
            assertEquals(url, result.url)
        }
    }

    @Test
    fun `rewrite is idempotent on its own output`() {
        val first = EasyProxyUrlRewriter.rewrite(
            url = "https://cdn.example.com/live/index.m3u8",
            config = enabledConfig
        )
        assertTrue(first.rewritten)
        val second = EasyProxyUrlRewriter.rewrite(
            url = first.url,
            config = enabledConfig
        )
        assertFalse(second.rewritten)
        assertEquals(first.url, second.url)
    }

    @Test
    fun `invalid or unsupported urls are returned untouched`() {
        val urls = listOf(
            "",
            "   ",
            "magnet:?xt=urn:btih:abc",
            "file:///storage/video.mp4",
            "rtmp://stream.example.com/live",
            "not a url at all"
        )
        urls.forEach { url ->
            val result = EasyProxyUrlRewriter.rewrite(url = url, config = enabledConfig)
            assertFalse("expected skip for '$url'", result.rewritten)
            assertEquals(url, result.url)
        }
    }

    @Test
    fun `normalizeBaseUrl handles schemes ports paths and ipv6`() {
        assertNull(EasyProxyUrlRewriter.normalizeBaseUrl(null))
        assertNull(EasyProxyUrlRewriter.normalizeBaseUrl("  "))
        assertNull(EasyProxyUrlRewriter.normalizeBaseUrl("ftp://host:21"))
        assertNull(EasyProxyUrlRewriter.normalizeBaseUrl("http://"))
        assertEquals(
            "http://10.0.2.2:7860",
            EasyProxyUrlRewriter.normalizeBaseUrl("  10.0.2.2:7860/  ")
        )
        assertEquals(
            "http://example.com",
            EasyProxyUrlRewriter.normalizeBaseUrl("HTTP://Example.COM:80/")
        )
        assertEquals(
            "https://example.com",
            EasyProxyUrlRewriter.normalizeBaseUrl("https://example.com:443/")
        )
        assertEquals(
            "https://example.com:8443/sub",
            EasyProxyUrlRewriter.normalizeBaseUrl(" https://example.com:8443/sub/ ")
        )
        assertEquals(
            "http://[::1]:7860",
            EasyProxyUrlRewriter.normalizeBaseUrl("http://[::1]:7860/")
        )
    }

    @Test
    fun `base url with path and validation failure are handled`() {
        val withPath = EasyProxyUrlRewriter.rewrite(
            url = "https://cdn.example.com/movie.mp4",
            config = EasyProxyConfig(enabled = true, baseUrl = "https://proxy.example.com/easy/")
        )
        assertTrue(withPath.rewritten)
        assertTrue(withPath.url.startsWith("https://proxy.example.com/easy/proxy/stream?d="))

        val invalidBase = EasyProxyUrlRewriter.rewrite(
            url = "https://cdn.example.com/movie.mp4",
            config = EasyProxyConfig(enabled = true, baseUrl = "ftp://proxy.example.com")
        )
        assertFalse(invalidBase.rewritten)
        assertEquals("https://cdn.example.com/movie.mp4", invalidBase.url)
    }
}
