package fr.poignet.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TelegramFormatTest {
    private val prefs = RelayFormat.Prefs()
    private fun notif(body: String = "Tu rentres à quelle heure ?", silent: Boolean = false) =
        Notif(id = "n1", pkg = "com.whatsapp", app = "WhatsApp", title = "Maman", body = body, time = 1, cat = "msg", silent = silent)

    @Test
    fun notificationIsTitleThenText() {
        assertEquals("Maman · WhatsApp\nTu rentres à quelle heure ?", TelegramFormat.from(notif(), prefs)!!.text)
    }

    @Test
    fun discreetAndSilentAndDisabled() {
        assertEquals("WhatsApp\nNouveau message", TelegramFormat.from(notif(), prefs.copy(discreet = true))!!.text)
        assertTrue(TelegramFormat.from(notif(silent = true), prefs)!!.silent) // envoyé sans vibrer, pas perdu
        assertNull(TelegramFormat.from(notif(), prefs.copy(notifications = false)))
        assertNull(TelegramFormat.from(CallEvent(cid = "c", state = "ringing"), prefs.copy(calls = false)))
    }

    @Test
    fun callsShowWhoIsCalling() {
        val ring = TelegramFormat.from(CallEvent(cid = "c", state = "ringing", name = "Maman", num = "+33612345678"), prefs)!!
        assertEquals("📞 Appel entrant\nMaman\n+33612345678\n\n${TelegramFormat.CALL_HINT}", ring.text)
        assertEquals("❌ Appel WhatsApp manqué\nLéa", TelegramFormat.from(CallEvent(cid = "c", state = "missed", src = "whatsapp", name = "Léa"), prefs)!!.text)
        assertNull(TelegramFormat.from(CallEvent(cid = "c", state = "ended"), prefs))
    }

    @Test
    fun longTextStaysUnderTelegramLimit() {
        val t = TelegramFormat.from(notif(body = "é".repeat(10_000)), prefs)!!.text
        assertTrue(t.length < 4096)
    }

    @Test
    fun tokenCheck() {
        assertTrue(TelegramFormat.isValidToken("123456789:AAHdqTcvCH1vGWJxfSeofSAs0K5PALDsaw"))
        assertTrue(TelegramFormat.isValidToken(" 123456789:AAHdqTcvCH1vGWJxfSeofSAs0K5PALDsaw "))
        assertFalse(TelegramFormat.isValidToken("123456789"))
        assertFalse(TelegramFormat.isValidToken("abc:AAHdqTcvCH1vGWJxfSeofSAs0K5PALDsaw"))
    }

    @Test
    fun ownBotNotificationsAreRecognised() {
        assertTrue(TelegramFormat.isOwnBotNotification("org.telegram.messenger", "Poignet", "Poignet"))
        assertTrue(TelegramFormat.isOwnBotNotification("org.telegram.messenger", "Poignet (3 messages)", "Poignet"))
        assertFalse(TelegramFormat.isOwnBotNotification("org.telegram.messenger", "Maman", "Poignet"))
        assertFalse(TelegramFormat.isOwnBotNotification("com.whatsapp", "Poignet", "Poignet"))
        assertFalse(TelegramFormat.isOwnBotNotification("org.telegram.messenger", "Poignet", ""))
        // Bot renommé : reconnu grâce à la marque invisible.
        assertTrue(TelegramFormat.isOwnBotNotification("org.telegram.messenger", "Nouveau nom", "Poignet", "${TelegramFormat.MARK}Maman · WhatsApp"))
        assertFalse(TelegramFormat.isOwnBotNotification("com.whatsapp", "Nouveau nom", "Poignet", "${TelegramFormat.MARK}x"))
    }

    @Test
    fun incomingCallHasAnswerButtons() {
        val quick = listOf("Je te rappelle", "En réunion")
        val ring = TelegramFormat.from(CallEvent(cid = "gsm-1", state = "ringing", name = "Maman", num = "+33612345678"), prefs, quick)!!
        assertEquals("gsm-1", ring.cid)
        val data = ring.buttons.flatten().map { it.second }
        assertEquals(listOf("a|gsm-1", "r|gsm-1", "m|gsm-1", "s|gsm-1|0", "s|gsm-1|1"), data)
        assertTrue(data.all { it.toByteArray().size <= 64 })
        // Appel WhatsApp : pas de SMS possible ; appel non contrôlable : pas de boutons.
        val wa = TelegramFormat.from(CallEvent(cid = "w", state = "ringing", src = "whatsapp", name = "Léa"), prefs, quick)!!
        assertEquals(3, wa.buttons.flatten().size)
        assertTrue(wa.text.endsWith(TelegramFormat.CALL_HINT_NO_SMS))
        assertTrue(TelegramFormat.from(CallEvent(cid = "g", state = "ringing", canAnswer = false), prefs)!!.buttons.isEmpty())
        // Identifiant trop long : « * » = l'appel qui sonne.
        assertEquals("a|*", TelegramFormat.callButtons("x".repeat(80), emptyList())[0][0].second)
    }

    @Test
    fun watchButtonsAndRepliesBecomeCommands() {
        val quick = listOf("Je te rappelle")
        assertEquals(TelegramFormat.Command.Accept, TelegramFormat.parseCallback("a|gsm-1", quick)!!.cmd)
        assertEquals("gsm-1", TelegramFormat.parseCallback("r|gsm-1", quick)!!.cid)
        assertEquals(TelegramFormat.Command.Sms("Je te rappelle"), TelegramFormat.parseCallback("s|gsm-1|0", quick)!!.cmd)
        assertNull(TelegramFormat.parseCallback("s|gsm-1|5", quick))
        assertNull(TelegramFormat.parseCallback("zz", quick))
        assertEquals(TelegramFormat.Command.Accept, TelegramFormat.parseReply("1"))
        assertEquals(TelegramFormat.Command.Accept, TelegramFormat.parseReply("Décrocher !"))
        assertEquals(TelegramFormat.Command.Accept, TelegramFormat.parseReply("👍"))
        assertEquals(TelegramFormat.Command.Reject, TelegramFormat.parseReply("non"))
        assertEquals(TelegramFormat.Command.Silence, TelegramFormat.parseReply("3"))
        assertEquals(TelegramFormat.Command.Sms("J'arrive dans 5 minutes"), TelegramFormat.parseReply(" J'arrive dans 5 minutes "))
        assertNull(TelegramFormat.parseReply("/start"))
        assertNull(TelegramFormat.parseReply("  "))
    }

    @Test
    fun messagesCanBeAnsweredFromTheWatch() {
        val n = notif().copy(acts = listOf(NotifAction(0, "Marquer comme lu"), NotifAction(1, "Répondre", input = true, sugg = listOf("D'accord", ""))))
        val out = TelegramFormat.from(n, prefs)!!
        assertEquals(1, out.replyAction)
        assertEquals("n1", out.notifId)
        assertEquals(listOf("D'accord", "👍", "OK"), out.quick)
        assertEquals(listOf("q|0", "q|1", "q|2", "l"), out.buttons.flatten().map { it.second })
        assertEquals("Maman · WhatsApp", out.label)
        // Sans action de réponse : seulement « Lu ».
        val plain = TelegramFormat.from(notif(), prefs)!!
        assertNull(plain.replyAction)
        assertEquals(listOf("l"), plain.buttons.flatten().map { it.second })
        // Mode discret : on ne nomme pas l'expéditeur dans les confirmations.
        assertEquals("WhatsApp", TelegramFormat.from(n, prefs.copy(discreet = true))!!.label)
        assertEquals(TelegramFormat.NotifTap.Quick(2), TelegramFormat.parseNotifTap("q|2"))
        assertEquals(TelegramFormat.NotifTap.Read, TelegramFormat.parseNotifTap("l"))
        assertNull(TelegramFormat.parseNotifTap("a|gsm-1"))
    }

    @Test
    fun replyGoesToTheRightPerson() {
        val now = 10_000_000L
        val maman = TelegramFormat.Sent("n1", 1, emptyList(), "Maman · WhatsApp", now - 60_000)
        val paul = TelegramFormat.Sent("n2", 1, emptyList(), "Paul · SMS", now - 10_000)
        val noReply = TelegramFormat.Sent("n3", null, emptyList(), "Banque", now)
        val call = CallEvent(cid = "c", state = "missed", name = "Léa", num = "0600000000")
        // Message cité : toujours lui, même s'il y a plus récent.
        assertEquals(TelegramFormat.ReplyTarget.ToNotif(maman), TelegramFormat.pickReplyTarget(maman, paul, null, now))
        assertTrue(TelegramFormat.pickReplyTarget(noReply, paul, null, now) is TelegramFormat.ReplyTarget.None)
        // Sinon : le plus récent entre conversation et appel manqué.
        assertEquals(TelegramFormat.ReplyTarget.ToNotif(paul), TelegramFormat.pickReplyTarget(null, paul, call to now - 30_000, now))
        assertEquals(TelegramFormat.ReplyTarget.ToCaller(call), TelegramFormat.pickReplyTarget(null, maman, call to now - 30_000, now))
        // Trop ancien (> 15 min) : on demande de citer le message.
        assertTrue(TelegramFormat.pickReplyTarget(null, paul.copy(at = now - 16 * 60_000), null, now) is TelegramFormat.ReplyTarget.None)
        // Appel WhatsApp manqué : pas de SMS possible.
        assertTrue(TelegramFormat.pickReplyTarget(null, null, call.copy(src = "whatsapp") to now, now) is TelegramFormat.ReplyTarget.None)
    }

    @Test
    fun botCommands() {
        assertEquals(TelegramFormat.BotCommand.HELP, TelegramFormat.parseBotCommand("/start poignet"))
        assertEquals(TelegramFormat.BotCommand.RING, TelegramFormat.parseBotCommand("/sonner@PoignetBot"))
        assertEquals(TelegramFormat.BotCommand.STATUS, TelegramFormat.parseBotCommand("/etat"))
        assertNull(TelegramFormat.parseBotCommand("sonner"))
        assertNull(TelegramFormat.parseBotCommand("/inconnu"))
        assertTrue(TelegramFormat.BotCommand.entries.all { it.cmd.matches(Regex("^[a-z0-9_]{1,32}$")) })
    }
}
