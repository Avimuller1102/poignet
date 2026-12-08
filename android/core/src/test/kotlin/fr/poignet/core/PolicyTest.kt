package fr.poignet.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyTest {
    @Test
    fun ownRepliesAreNotForwarded() {
        val p = NotificationPolicy { 1_000_000 }
        val prefs = PolicyPrefs(silentWhenPhoneInUse = false)
        val base = NotificationInput(key = "k-self", pkg = "com.whatsapp", appLabel = "WhatsApp", selfName = "Moi",
            messages = listOf(StyledMessage("Léa", "Tu viens ?", 1)))
        assertTrue(p.decide(base, prefs, 600, false) is Decision.Forward)
        // La réponse envoyée depuis la montre réapparaît dans la conversation : pas de nouvelle alerte.
        val afterReply = base.copy(messages = base.messages + StyledMessage("", "J'arrive", 2))
        assertTrue(p.decide(afterReply, prefs, 600, false) is Decision.Skip)
        val named = base.copy(messages = afterReply.messages + StyledMessage("Moi", "Dans 5 min", 3))
        assertTrue(p.decide(named, prefs, 600, false) is Decision.Skip)
        val answer = named.copy(messages = named.messages + StyledMessage("Léa", "Ok !", 4))
        val d = p.decide(answer, prefs, 600, false)
        assertTrue(d.toString(), d is Decision.Forward && d.notif.body == "Ok !")
    }

    private var now = 10_000_000L
    private val policy = NotificationPolicy { now }
    private val prefs = PolicyPrefs()

    private fun decide(n: NotificationInput, p: PolicyPrefs = prefs, minute: Int = 600, inUse: Boolean = false) =
        policy.decide(n, p, minute, inUse)

    private fun wa(key: String = "k1", vararg msgs: StyledMessage) = NotificationInput(
        key = key, pkg = "com.whatsapp", appLabel = "WhatsApp", title = "Léa", text = msgs.lastOrNull()?.text ?: "",
        messages = msgs.toList(), category = "msg",
        actions = listOf(ActionInput("Répondre", true, listOf("👍")), ActionInput("Marquer comme lu", false)),
    )

    @Test
    fun forwardsConversationWithOnlyNewMessages() {
        val d1 = decide(wa("k", StyledMessage("Léa", "Salut", 1)))
        assertTrue(d1 is Decision.Forward)
        val n1 = (d1 as Decision.Forward).notif
        assertEquals("Salut", n1.body)
        assertEquals("msg", n1.cat)
        assertTrue(n1.acts[0].input)
        // WhatsApp republie toute la conversation : seul le nouveau message part.
        val d2 = decide(wa("k", StyledMessage("Léa", "Salut", 1), StyledMessage("Léa", "Ça va ?", 2))) as Decision.Forward
        assertEquals("Ça va ?", d2.notif.body)
        // republication identique -> ignorée
        val d3 = decide(wa("k", StyledMessage("Léa", "Salut", 1), StyledMessage("Léa", "Ça va ?", 2)))
        assertTrue(d3 is Decision.Skip)
    }

    @Test
    fun groupConversationPrefixesSender() {
        val n = wa("g", StyledMessage("Paul", "On mange où ?", 5)).copy(conversationTitle = "Famille")
        val d = decide(n) as Decision.Forward
        assertEquals("Famille", d.notif.title)
        assertEquals("Paul : On mange où ?", d.notif.body)
    }

    @Test
    fun skipsNoiseAndRespectsAppRules() {
        val base = NotificationInput("x", "com.example", "Ex", "Titre", "Texte")
        assertTrue(decide(base.copy(isOngoing = true)) is Decision.Skip)
        assertTrue(decide(base.copy(isGroupSummary = true)) is Decision.Skip)
        assertTrue(decide(base.copy(isMediaStyle = true)) is Decision.Skip)
        assertTrue(decide(base.copy(importance = 2)) is Decision.Skip)
        assertTrue(decide(base.copy(pkg = "com.android.vending")) is Decision.Skip)
        assertTrue(decide(base.copy(pkg = "com.samsung.android.incallui")) is Decision.Skip)
        assertTrue(decide(base, prefs.copy(perApp = mapOf("com.example" to AppMode.OFF))) is Decision.Skip)
        assertTrue(decide(base, prefs.copy(perApp = mapOf("com.example" to AppMode.CONVERSATIONS_ONLY))) is Decision.Skip)
        assertTrue(decide(base, prefs.copy(enabled = false)) is Decision.Skip)
        assertTrue(decide(base.copy(title = "", text = "")) is Decision.Skip)
        assertTrue(decide(base) is Decision.Forward)
    }

    @Test
    fun deduplicatesSameContentAndCrossSmsApps() {
        val n = NotificationInput("a", "com.example", "Ex", "T", "B")
        assertTrue(decide(n) is Decision.Forward)
        assertTrue(decide(n) is Decision.Skip)
        now += 11 * 60_000
        assertTrue("après 10 min un rappel identique repart", decide(n) is Decision.Forward)

        val sms1 = NotificationInput("s1", "com.samsung.android.messaging", "Messages", "Banque", "Code 1234")
        val sms2 = sms1.copy(key = "s2", pkg = "com.google.android.apps.messaging")
        assertTrue(decide(sms1) is Decision.Forward)
        assertTrue(decide(sms2) is Decision.Skip)
    }

    @Test
    fun quietHoursAndPhoneInUseMakeSilent() {
        val n = NotificationInput("q", "com.example", "Ex", "T", "B")
        val p = prefs.copy(quietStart = 22 * 60, quietEnd = 7 * 60)
        assertTrue(NotificationPolicy.inQuietHours(p, 23 * 60))
        assertTrue(NotificationPolicy.inQuietHours(p, 3 * 60))
        assertTrue(!NotificationPolicy.inQuietHours(p, 12 * 60))
        val d = decide(n, p, minute = 23 * 60) as Decision.Forward
        assertTrue(d.notif.silent)
        val d2 = decide(n.copy(key = "q2"), prefs, inUse = true) as Decision.Forward
        assertTrue(d2.notif.silent)
        val d3 = decide(n.copy(key = "q3"), prefs.copy(silentWhenPhoneInUse = false), inUse = true) as Decision.Forward
        assertTrue(!d3.notif.silent)
    }

    @Test
    fun whatsappCallBecomesVoipCallWithActions() {
        val n = NotificationInput(
            "call1", "com.whatsapp", "WhatsApp", title = "Léa", text = "Appel vocal entrant", category = "call", isOngoing = true,
            actions = listOf(ActionInput("Refuser", false), ActionInput("Répondre", false)),
        )
        val d = decide(n) as Decision.VoipCall
        assertEquals("whatsapp", d.call.src)
        assertEquals("Léa", d.call.name)
        assertEquals(1, d.answerAction)
        assertEquals(0, d.declineAction)
        assertTrue("pas de double alerte", decide(n) is Decision.Skip)
        assertTrue(decide(n.copy(key = "call2"), prefs.copy(forwardVoipCalls = false)) is Decision.Skip)
    }

    @Test
    fun outgoingWhatsappCallIsNeverAnnouncedAsIncoming() {
        // Appel que l'on passe soi-même : seulement « Raccrocher ».
        val out = NotificationInput("o1", "com.whatsapp", "WhatsApp", title = "Léa", text = "Sonnerie…", category = "call", isOngoing = true,
            actions = listOf(ActionInput("Raccrocher", false), ActionInput("Haut-parleur", false)))
        assertTrue(decide(out) is Decision.Skip)
        // Même avec un bouton ambigu, le texte « Appel sortant » l'emporte.
        assertTrue(decide(out.copy(key = "o2", text = "Appel vocal sortant", actions = listOf(ActionInput("Accepter la vidéo", false)))) is Decision.Skip)
        // CallStyle Android : type 2 = en cours / sortant, même avec « Répondre ».
        assertTrue(decide(out.copy(key = "o3", text = "", callType = 2, actions = listOf(ActionInput("Répondre", false)))) is Decision.Skip)
        assertEquals("fin d'un appel sortant : rien à signaler", null, policy.callEnded("o1"))
    }

    @Test
    fun incomingWhatsappCallThenAnsweredThenEnded() {
        val ring = NotificationInput("c9", "com.whatsapp", "WhatsApp", title = "Léa", text = "Appel vocal entrant", category = "call", isOngoing = true,
            actions = listOf(ActionInput("Refuser", false), ActionInput("Répondre", false)))
        assertEquals("ringing", (decide(ring) as Decision.VoipCall).call.state)
        // Décroché : la notification devient « Appel en cours » avec « Raccrocher ».
        val active = ring.copy(text = "Appel en cours", actions = listOf(ActionInput("Raccrocher", false)))
        assertEquals("active", (decide(active) as Decision.VoipCall).call.state)
        assertTrue("« en cours » signalé une seule fois", decide(active) is Decision.Skip)
        assertEquals("ended", policy.callEnded("c9"))
        // Non décroché : appel manqué.
        decide(ring.copy(key = "c10"))
        assertEquals("pending", policy.callEnded("c10"))
        assertTrue("non décroché : manqué", policy.confirmMissed("c10"))
        // CallStyle type 1 = entrant.
        assertEquals("ringing", (decide(ring.copy(key = "c11", text = "", callType = 1)) as Decision.VoipCall).call.state)
    }

    @Test
    fun stableIds() {
        assertEquals(policy.idFor("abc"), policy.idFor("abc"))
        assertEquals(16, policy.idFor("abc").length)
    }

    @Test
    fun answeredCallWithNewNotificationIsNotMissed() {
        // Telegram : la sonnerie (clé t1) est remplacée par « appel en cours » (clé t2).
        val ring = NotificationInput("t1", "org.telegram.messenger", "Telegram", title = "Léa", text = "Appel Telegram entrant", category = "call", isOngoing = true,
            actions = listOf(ActionInput("Refuser", false), ActionInput("Répondre", false)))
        val r = decide(ring) as Decision.VoipCall
        assertEquals("pending", policy.callEnded("t1"))
        val ongoing = ring.copy(key = "t2", text = "Appel Telegram en cours", actions = listOf(ActionInput("Raccrocher", false)))
        val a = decide(ongoing) as Decision.VoipCall
        assertEquals("active", a.call.state)
        assertEquals("même appel pour la montre", r.call.cid, a.call.cid)
        assertTrue("pas d'appel manqué", !policy.confirmMissed("t1"))
        assertEquals(r.call.cid, policy.cidFor("t2"))
        assertEquals("ended", policy.callEnded("t2"))
    }

    @Test
    fun incomingWordsWinOverOutgoingOnes() {
        assertTrue(NotificationPolicy.looksIncoming("léa vous appelle…"))
        assertTrue(NotificationPolicy.looksIncoming("léa is calling you"))
        assertTrue(NotificationPolicy.looksIncoming("appel vidéo entrant"))
        assertTrue(!NotificationPolicy.looksIncoming("calling…"))
        assertTrue(!NotificationPolicy.looksIncoming("appel vocal sortant"))
        assertTrue(!NotificationPolicy.looksIncoming("appel whatsapp en cours"))
    }

    @Test
    fun missedCallNotificationOfVoipAppIsNotDuplicated() {
        val n = NotificationInput("m1", "com.whatsapp", "WhatsApp", title = "Léa", text = "Appel vocal manqué", category = "missed_call")
        assertTrue(decide(n) is Decision.Skip)
    }
}
