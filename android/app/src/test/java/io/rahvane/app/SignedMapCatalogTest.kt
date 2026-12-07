package io.rahvane.app

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class SignedMapCatalogTest {
    @get:Rule val folder = TemporaryFolder()
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private fun envelope(sequence: Int, id: String = "gorgan-next", hash: String = "a".repeat(64)): String {
        val region = JSONObject("""{"id":"$id","directory":"$id","name":"Gorgan","date":"2026-12-06",
            "bounds":[54.32,36.75,54.55,36.93],"margin":0.01,"assetBytes":4}""")
        val files = JSONObject()
        for (name in listOf("config.json","roads.geojson","places.json","tiles/0/001.gph"))
            files.put(name, JSONObject().put("bytes", 1).put("sha256", hash))
        val row = JSONObject().put("region", region).put("manifest", JSONObject().put("region", id).put("files", files))
            .put("url", "https://github.com/dibbed/rahvane/releases/download/maps-test/gorgan.zip")
        val payload = JSONObject().put("schema", 1).put("sequence", sequence)
            .put("maps", JSONArray(listOf(row))).toString().toByteArray()
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(keys.private)
            update(payload)
            sign()
        }
        return JSONObject().put("payload", Base64.getEncoder().encodeToString(payload))
            .put("signature", Base64.getEncoder().encodeToString(signature)).toString()
    }

    @Test fun signedCatalogPersistsAndRejectsRollbackAndTampering() {
        val store = MapCatalogStore(folder.root, keys.public)
        val first = envelope(2)
        assertEquals(2L, store.install(first, listOf(GORGAN)) { false }.sequence)
        assertEquals(2L, MapCatalogStore(folder.root, keys.public).read()!!.sequence)
        assertThrows(IllegalArgumentException::class.java) {
            store.install(envelope(1), listOf(GORGAN)) { false }
        }
        val tampered = JSONObject(first)
        val payload = Base64.getDecoder().decode(tampered.getString("payload"))
        payload[payload.lastIndex] = 32
        tampered.put("payload", Base64.getEncoder().encodeToString(payload))
        assertThrows(IllegalArgumentException::class.java) {
            store.install(tampered.toString(), listOf(GORGAN)) { false }
        }
        assertEquals(2L, store.read()!!.sequence)
    }

    @Test fun installedMapIdentityCannotChangeOrDisappear() {
        val store = MapCatalogStore(folder.root, keys.public)
        store.install(envelope(1), listOf(GORGAN)) { false }
        assertThrows(IllegalArgumentException::class.java) {
            store.install(envelope(2, hash = "b".repeat(64)), listOf(GORGAN)) { true }
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.install(envelope(2, id = "other-next"), listOf(GORGAN)) { true }
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.install(envelope(2, id = GORGAN.id), listOf(GORGAN)) { false }
        }
        assertEquals(2L, store.install(envelope(2, id = "other-next"), listOf(GORGAN)) { false }.sequence)
    }

    @Test fun onlyP256PublicKeysAreAccepted() {
        assertEquals(keys.public, catalogKey(keys.public.encoded))
        val other = KeyPairGenerator.getInstance("EC").apply { initialize(384) }.generateKeyPair()
        assertThrows(IllegalArgumentException::class.java) { catalogKey(other.public.encoded) }
    }
}
