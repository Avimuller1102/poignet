package fr.poignet.core

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RelayFormatTest {
    private val topic = "poignet-abcdefghijkmnpqrstu"
    private val prefs = RelayFormat.Prefs()

    private fun notif(title: String = "Maman", body: String = "Tu rentres à quelle heure ?", app: String = "WhatsApp", silent: Boolean = false, cat: String = "msg") =
        Notif(id = "n1", pkg = "com.whatsapp", app = app, title = title, body = body, time = 1, cat = cat, silent = silent)

    @Test
    fun messageShowsSenderAppAndText() {
        val m = RelayFormat.from(notif(), topic, prefs)!!
        assertEquals("Maman · WhatsApp", m.title)
        assertEquals("Tu rentres à quelle heure ?", m.message)
        assertEquals(3, m.priority)
        assertEquals(topic, m.topic)
    }

    @Test
    fun titleAlreadyContainingAppIsNotRepeated() {
        assertEquals("Gmail", RelayFormat.from(notif(title = "Gmail", app = "Gmail"), topic, prefs)!!.title)
        assertEquals("WhatsApp", RelayFormat.from(notif(title = ""), topic, prefs)!!.title)
    }

    @Test
    fun silentUpdatesAreNotRelayed() {
        assertNull(RelayFormat.from(notif(silent = true), topic, prefs))
    }

    @Test
    fun discreetModeHidesContent() {
        val m = RelayFormat.from(notif(), topic, prefs.copy(discreet = true))!!
        assertEquals("WhatsApp", m.title)
        assertEquals("Nouveau message", m.message)
        assertTrue("Maman" !in m.title + m.message)
    }

    @Test
    fun longTextIsShortenedUnderNtfyLimit() {
        val m = RelayFormat.from(notif(body = "é".repeat(5000)), topic, prefs)!!
        val bytes = Json.encodeToString(RelayFormat.NtfyMessage.serializer(), m).toByteArray().size
        assertTrue(bytes < 4096, "message JSON trop gros : $bytes octets")
        assertTrue(m.message.endsWith("…"))
    }

    @Test
    fun ringingCallIsUrgentWithCallerNameAndNumber() {
        val m = RelayFormat.from(CallEvent(cid = "gsm-1", state = "ringing", name = "Maman", num = "+33612345678"), topic, prefs)!!
        assertEquals("Appel entrant", m.title)
        assertEquals("Maman\n+33612345678", m.message)
        assertEquals(5, m.priority)
    }

    @Test
    fun hiddenNumberAndVoipLabels() {
        assertEquals("Numéro masqué", RelayFormat.from(CallEvent(cid = "gsm-1", state = "ringing"), topic, prefs)!!.message)
        assertEquals("Appel WhatsApp entrant", RelayFormat.from(CallEvent(cid = "w", state = "ringing", src = "whatsapp", name = "Léa"), topic, prefs)!!.title)
    }

    @Test
    fun missedCallIsRelayedButNotOtherStates() {
        assertEquals("Appel manqué", RelayFormat.from(CallEvent(cid = "gsm-1", state = "missed", num = "0612"), topic, prefs)!!.title)
        for (s in listOf("active", "dialing", "held", "ended")) assertNull(RelayFormat.from(CallEvent(cid = "gsm-1", state = s), topic, prefs))
    }

    @Test
    fun preferencesDisableEachKind() {
        assertNull(RelayFormat.from(notif(), topic, prefs.copy(notifications = false)))
        assertNull(RelayFormat.from(CallEvent(cid = "gsm-1", state = "ringing"), topic, prefs.copy(calls = false)))
        assertNull(RelayFormat.from(PhoneStatus(bat = 50, chg = false), topic, prefs))
    }

    @Test
    fun generatedTopicsAreValidAndUnique() {
        val a = RelayFormat.newTopic(); val b = RelayFormat.newTopic()
        assertTrue(RelayFormat.isValidTopic(a)); assertTrue(a != b)
        assertTrue(!RelayFormat.isValidTopic("court"))
        assertTrue(!RelayFormat.isValidTopic("poignet avec espaces 123456"))
    }
}
