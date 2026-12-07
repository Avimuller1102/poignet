package fr.poignet.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File

/** Relit les enveloppes produites par la suite Swift (sens montre -> téléphone). Ignoré si le fichier est absent. */
class SwiftVectorsTest {
    @Test
    fun kotlinDecodesSwiftMessages() {
        val f = File(System.getProperty("poignet.vectorsOut") ?: return).resolveSibling("swift-vectors.json")
        if (!f.exists()) { println("swift-vectors.json absent : test ignoré"); return }
        val root = Json.parseToJsonElement(f.readText()).jsonObject
        val keys = PairKeys(root["master"]!!.jsonPrimitive.content.hexToBytes())
        val engine = LinkEngine(keys)
        val items = root["items"]!!.jsonArray
        for (it in items) {
            val o = it.jsonObject
            val msg = engine.handleUplink(o["envelope"]!!.jsonPrimitive.content.hexToBytes(), Transport.LOOPBACK)
            assertNotNull("décodage ${o["type"]}", msg)
            assertEquals(o["type"]!!.jsonPrimitive.content, MsgCodec.typeOf(MsgCodec.encode(msg!!)))
            if (msg is RunAction) assertEquals("J'arrive 🚗", msg.text)
            if (msg is Hello) assertEquals(42L, msg.since)
        }
        println("Swift -> Kotlin : ${items.size} messages décodés")
    }
}
