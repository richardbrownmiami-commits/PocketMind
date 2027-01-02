package com.pocketmind.reply

import com.pocketmind.LocalIntentKind
import com.pocketmind.LocalQueryAction
import com.pocketmind.LocalQuestionParser
import org.junit.Assert.assertEquals
import org.junit.Test

/** Hinglish questions must reach PocketMind's existing question rules with the right meaning. */
class HinglishParserTest {
    private val parser = LocalQuestionParser()
    private fun parse(text: String) = parser.parse(Hinglish.toEnglish(text).text)

    @Test fun missedCallsToday() {
        val q = parse("aaj kitne miss call aaye")!!
        assertEquals(LocalIntentKind.CALLS, q.kind)
        assertEquals(3, q.callType)
        assertEquals("today", q.datePhrase)
        assertEquals(LocalQueryAction.COUNT, q.action)
    }

    @Test fun callsFromPerson() {
        val q = parse("papa ka call aaya kya")!!
        assertEquals(LocalIntentKind.CALLS, q.kind)
        assertEquals("papa", q.contact)
    }

    @Test fun smsFromSenderToday() {
        val q = parse("aaj bank ke sms dikhao")!!
        assertEquals(LocalIntentKind.SMS, q.kind)
        assertEquals("bank", q.contact)
        assertEquals("today", q.datePhrase)
    }

    @Test fun whatsappNotifications() {
        val q = parse("aaj ke whatsapp notifications dikhao")!!
        assertEquals(LocalIntentKind.NOTIFICATIONS, q.kind)
        assertEquals("whatsapp", q.source)
        assertEquals("today", q.datePhrase)
    }

    @Test fun lastThreeDays() {
        val q = parse("pichle 3 din ke missed calls dikhao")!!
        assertEquals("last 3 days", q.datePhrase)
        assertEquals(3, q.callType)
    }

    @Test fun noDateMeansNoTimeLimit() {
        val q = parse("unread messages dikhao")!!
        assertEquals(LocalIntentKind.SMS, q.kind)
        assertEquals(true, q.unreadOnly)
        assertEquals(null, q.datePhrase)
    }
}
