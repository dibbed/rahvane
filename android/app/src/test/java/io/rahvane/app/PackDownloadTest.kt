package io.rahvane.app

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream

class PackDownloadTest {
    @get:Rule val folder = TemporaryFolder()
    private val url = "https://maps.example.test/gorgan.zip"
    private val data = ByteArray(16000) { (it % 251).toByte() }
    private fun response(offset: Int = 0, tag: String? = "\"v1\"", status: Int = 200) =
        PackResponse(status, tag, data.size.toLong() - offset,
            if (status == 206) "bytes $offset-${data.lastIndex}/${data.size}" else null,
            ByteArrayInputStream(data.copyOfRange(offset, data.size))) {}

    @Test fun pauseAndResumeWithExactRangeAndStrongValidator() {
        val store = PackDownload(folder.root, { Long.MAX_VALUE })
        var received = 0L
        val first = store.fetch(url, { received >= 8192 }, { received = it }, { _, offset, tag ->
            assertEquals(0L, offset)
            assertNull(tag)
            response()
        }) { error("Must not install a partial file") }
        assertFalse(first.complete)
        assertEquals(8192L, first.bytes)
        val second = store.fetch(url, { false }, {}, { _, offset, tag ->
            assertEquals(8192L, offset)
            assertEquals("\"v1\"", tag)
            response(offset.toInt(), status = 206)
        }) { file -> assertArrayEquals(data, file.readBytes()) }
        assertTrue(second.complete)
        assertFalse(folder.root.resolve("download.part").exists())
    }

    @Test fun fullResponseRestartsInsteadOfAppendingAndBadRangeFailsClosed() {
        val store = PackDownload(folder.root, { Long.MAX_VALUE })
        fun partial() {
            var count = 0L
            store.fetch(url, { count >= 8192 }, { count = it }, { _, _, _ -> response() }) {}
        }
        partial()
        store.fetch(url, { false }, {}, { _, _, _ -> response(tag = "\"v2\"") }) {
            assertArrayEquals(data, it.readBytes())
        }
        partial()
        assertThrows(IllegalArgumentException::class.java) {
            store.fetch(url, { false }, {}, { _, _, _ -> response(7000, status = 206) }) {
                error("Wrong range cannot be installed")
            }
        }
        assertFalse(folder.root.resolve("download.part").exists())
    }

    @Test fun rejectsUnsafeUrlsAndDoesNotResumeWeakValidator() {
        for (invalid in listOf("http://maps.example.test/pack.zip", "https://user:pass@maps.example.test/pack.zip",
            "https://maps.example.test/pack.zip?token=secret", "https://maps.example.test:8443/pack.zip")) {
            assertThrows(IllegalArgumentException::class.java) { validatePackUrl(invalid) }
        }
        val store = PackDownload(folder.root, { Long.MAX_VALUE })
        var count = 0L
        store.fetch(url, { count >= 8192 }, { count = it }, { _, _, _ -> response(tag = "W/\"v1\"") }) {}
        store.fetch(url, { false }, {}, { _, offset, tag ->
            assertEquals(0L, offset)
            assertNull(tag)
            response()
        }) { assertArrayEquals(data, it.readBytes()) }
    }

    @Test fun failedVerificationDiscardsCompletedArchiveAndRetainsNoPartial() {
        val store = PackDownload(folder.root, { Long.MAX_VALUE })
        assertThrows(IllegalArgumentException::class.java) {
            store.fetch(url, { false }, {}, { _, _, _ -> response() }) {
                throw IllegalArgumentException("Untrusted map digest")
            }
        }
        assertFalse(folder.root.resolve("download.part").exists())
        assertFalse(folder.root.resolve("download.json").exists())
    }

    @Test fun transportFailurePreservesPartialForTheSameUrlOnly() {
        val store = PackDownload(folder.root, { Long.MAX_VALUE })
        val broken = object : java.io.InputStream() {
            private var sent = false
            override fun read(): Int = error("Expected buffered read")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (sent) throw java.io.IOException("Connection interrupted")
                sent = true
                data.copyInto(buffer, offset, 0, length)
                return length
            }
        }
        assertThrows(java.io.IOException::class.java) {
            store.fetch(url, { false }, {}, { _, _, _ ->
                PackResponse(200, "\"v1\"", data.size.toLong(), null, broken) {}
            }) { error("Incomplete download") }
        }
        assertEquals(8192L, folder.root.resolve("download.part").length())
        store.fetch(url.replace("gorgan", "other"), { false }, {}, { _, offset, tag ->
            assertEquals(0L, offset)
            assertNull(tag)
            response()
        }) { assertArrayEquals(data, it.readBytes()) }
    }

    @Test fun permitsOnlyTheProjectReleaseAssetRedirect() {
        val source = java.net.URI("https://github.com/dibbed/rahvane/releases/download/maps-v1/gorgan.zip")
        val target = "https://release-assets.githubusercontent.com/github-production-release-asset/1/2?signature=fixture"
        assertEquals(java.net.URI(target), releaseRedirect(source, target))
        for (invalid in listOf("https://example.test/pack.zip", "http://release-assets.githubusercontent.com/github-production-release-asset/1",
            "https://release-assets.githubusercontent.com.evil.test/github-production-release-asset/1",
            "https://user@release-assets.githubusercontent.com/github-production-release-asset/1")) {
            assertThrows(IllegalArgumentException::class.java) { releaseRedirect(source, invalid) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            releaseRedirect(java.net.URI("https://github.com/other/project/releases/download/v1/pack.zip"), target)
        }
    }
}
