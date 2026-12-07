package io.rahvane.app

import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackHttpsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun realTlsTransportPausesAndResumesWithRange() {
        val keyFile = folder.root.resolve("fixture.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool" +
            if (System.getProperty("os.name").startsWith("Windows")) ".exe" else "")
        val password = "test-fixture".toCharArray()
        val process = ProcessBuilder(keytool.absolutePath, "-genkeypair", "-alias", "loopback",
            "-keyalg", "EC", "-groupname", "secp256r1", "-validity", "1", "-dname", "CN=localhost",
            "-ext", "SAN=IP:127.0.0.1", "-storetype", "PKCS12", "-keystore", keyFile.absolutePath,
            "-storepass", String(password), "-keypass", String(password))
            .redirectErrorStream(true).start()
        try {
            check(process.waitFor(30, TimeUnit.SECONDS)) { "Temporary TLS key generation timed out" }
            check(process.exitValue() == 0) { "Temporary TLS key generation failed" }
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
        val keys = KeyStore.getInstance("PKCS12").apply {
            keyFile.inputStream().use { load(it, password) }
        }
        val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keys, password)
        }
        val trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(keys)
        }
        val tls = SSLContext.getInstance("TLS").apply {
            init(keyManagers.keyManagers, trustManagers.trustManagers, null)
        }
        val bytes = ByteArray(24_000) { (it % 239).toByte() }
        val etag = "\"loopback-v1\""
        val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.httpsConfigurator = HttpsConfigurator(tls)
        server.createContext("/pack.zip") { exchange ->
            try {
                val range = exchange.requestHeaders.getFirst("Range")
                val offset = range?.removePrefix("bytes=")?.removeSuffix("-")?.toIntOrNull() ?: 0
                val valid = exchange.requestHeaders.getFirst("Accept-Encoding") == "identity" &&
                    (range == null || (offset in 1 until bytes.size &&
                        range == "bytes=$offset-" && exchange.requestHeaders.getFirst("If-Range") == etag))
                if (!valid) {
                    exchange.sendResponseHeaders(400, -1)
                } else {
                    exchange.responseHeaders.set("ETag", etag)
                    if (range != null) {
                        exchange.responseHeaders.set("Content-Range", "bytes $offset-${bytes.lastIndex}/${bytes.size}")
                    }
                    exchange.sendResponseHeaders(if (range == null) 200 else 206, (bytes.size - offset).toLong())
                    exchange.responseBody.use { it.write(bytes, offset, bytes.size - offset) }
                }
            } finally { exchange.close() }
        }
        server.start()
        try {
            val store = PackDownload(folder.root.resolve("cache"), { Long.MAX_VALUE })
            val url = "https://maps.example.test/pack.zip"
            val open: (String, Long, String?) -> PackResponse = { source, offset, tag ->
                openPackResponse(source, offset, tag) {
                    (URI("https://127.0.0.1:${server.address.port}/pack.zip").toURL()
                        .openConnection() as HttpsURLConnection).apply {
                        sslSocketFactory = tls.socketFactory
                    }
                }
            }
            var count = 0L
            val partial = store.fetch(url, { count >= 8192 }, { count = it }, open) {
                error("Partial archive must not be installed")
            }
            assertFalse(partial.complete)
            assertTrue(partial.bytes in 8192L until bytes.size.toLong())
            val resumed = store.fetch(url, { false }, {}, open) {
                assertArrayEquals(bytes, it.readBytes())
            }
            assertTrue(resumed.complete)
            assertEquals(bytes.size.toLong(), resumed.bytes)
        } finally { server.stop(0) }
    }
}
