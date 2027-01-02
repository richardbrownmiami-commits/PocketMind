package com.pocketmind.reply

import com.pocketmind.LocalIntent
import com.pocketmind.LocalIntentKind
import com.pocketmind.LocalQueryAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ReplyEngineTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = LocalDateTime.of(2027, 1, 5, 18, 0).atZone(zone).toInstant().toEpochMilli()
    private val hour = 3_600_000L
    private val hi = Phrasing(ReplyVariety(fixed = true), ReplyLanguage.HINGLISH)
    private val en = Phrasing.FIXED

    @Test fun hinglishQuestionsBecomeEnglishQuestions() {
        val r = Hinglish.toEnglish("aaj kitne miss call aaye")
        assertTrue(r.isHinglish)
        assertTrue(r.text, r.text.startsWith("check "))
        assertTrue(r.text, r.text.contains("missed call"))
        assertTrue(r.text, r.text.contains("today"))
        val s = Hinglish.toEnglish("kal ke messages dikhao")
        assertTrue(s.text, s.text.startsWith("show "))
        assertTrue(s.text, s.text.contains("yesterday"))
    }

    @Test fun englishIsLeftAlone() {
        val r = Hinglish.toEnglish("show missed calls today")
        assertFalse(r.isHinglish)
        assertEquals("show missed calls today", r.text)
    }

    @Test fun reminderTalkIsLeftForTheReminderFlow() {
        val text = "kal subah 7 baje alarm laga do"
        assertEquals(text, Hinglish.toEnglish(text).text)
    }

    @Test fun missedCallAnswerNamesCallersAndLastTime() {
        val f = NaturalAnswer.CallFacts(3, CallTypes.MISSED, "today", null, listOf("Ravi" to 2, "Mom" to 1),
            EventRow("Ravi", "", now - hour, CallTypes.MISSED), yesNo = false, latestOnly = false)
        val text = NaturalAnswer.calls(f, now, zone, en)
        assertTrue(text, text.contains("3 missed calls"))
        assertTrue(text, text.contains("Ravi ×2"))
        assertTrue(text, text.contains("Mom ×1"))
        assertTrue(text, text.contains("5:00 PM"))
        val hinglish = NaturalAnswer.calls(f, now, zone, hi)
        assertTrue(hinglish, hinglish.contains("aaj"))
    }

    @Test fun noDateMeansAllSavedHistory() {
        val f = NaturalAnswer.MessageFacts(0, false, null, "Bank", emptyList(), null, false)
        val text = NaturalAnswer.messages("text message", f, now, zone, en)
        assertTrue(text, text.contains("in all saved history"))
    }

    @Test fun missedCallFromContactNotCalledBackIsFlagged() {
        val calls = listOf(
            EventRow("Papa", "", now - 30 * 60_000L, CallTypes.MISSED),
            EventRow("Papa", "", now - 60 * 60_000L, CallTypes.MISSED),
            EventRow("Papa", "", now - 90 * 60_000L, CallTypes.MISSED),
            EventRow("+91 98765 43210", "", now - hour, CallTypes.MISSED)
        )
        val out = InsightRules.forCalls(calls, emptyList(), now, zone)
        assertEquals(1, out.size)
        assertEquals(InsightLevel.URGENT, out[0].level)
        assertTrue(out[0].english, out[0].english.contains("Papa called 3 times"))
    }

    @Test fun calledBackMeansNoHeadsUp() {
        val calls = listOf(EventRow("Ravi", "", now - 2 * hour, CallTypes.MISSED))
        val later = listOf(EventRow("Ravi", "", now - hour, CallTypes.OUTGOING, durationSec = 0))
        assertTrue(InsightRules.forCalls(calls, later, now, zone).isEmpty())
    }

    @Test fun billAndMoneyOutAreReported() {
        val rows = listOf(
            EventRow("HDFCBK", "Rs 1,200 debited from your a/c for UPI payment", now - hour),
            EventRow("AIRTEL", "Your bill of Rs 499 is due on 7 Jan", now - 2 * hour)
        )
        val out = InsightRules.forMessages(rows, true, now, zone) { r ->
            if (r.who == "AIRTEL") Flag(true, "Rs 499", now + 24 * hour) else null
        }
        assertTrue(out.any { it.rule == "bill_due" && it.level == InsightLevel.URGENT })
        val money = out.first { it.rule == "money_left_account" }
        assertTrue(money.english, money.english.contains("₹1,200"))
    }

    @Test fun otpIsNeverAHeadsUp() {
        val rows = listOf(EventRow("BANK", "Your OTP is 123456. Rs 500 debited", now - hour))
        assertTrue(InsightRules.forMessages(rows, true, now, zone) { Flag(false, null, null) }.isEmpty())
    }

    @Test fun composerPutsUrgentFirstAndAttentionAfter() {
        val text = AnswerComposer.compose("Answer.", listOf(
            Insight(InsightLevel.ATTENTION, "a", "Check A", "A"), Insight(InsightLevel.URGENT, "u", "Now U", "U")), false)
        assertTrue(text, text.startsWith("🚨 Now U"))
        assertTrue(text, text.indexOf("Answer.") < text.indexOf("Check A"))
    }

    @Test fun sameMeaningCountsAsOneQuestionAndBecomesUsualAt10() {
        val stats = QuestionStats(MemoryTextStore())
        val q = LocalIntent(LocalIntentKind.CALLS, datePhrase = "today", callType = CallTypes.MISSED, action = LocalQueryAction.COUNT)
        repeat(9) { stats.record(q, now - it * hour) }
        assertTrue(stats.habits(now).isEmpty())
        assertEquals(10, stats.record(q.copy(), now))
        val habits = stats.habits(now)
        assertEquals(1, habits.size)
        assertEquals(q, habits[0].intent)
    }

    @Test fun fixedDatesAreNotAutoAnswered() {
        val stats = QuestionStats(MemoryTextStore())
        val q = LocalIntent(LocalIntentKind.SMS, datePhrase = "3 january 2027")
        repeat(12) { stats.record(q, now) }
        assertTrue(stats.habits(now).isEmpty())
    }

    @Test fun countsSurviveRestartAndResetClears() {
        val store = MemoryTextStore()
        val q = LocalIntent(LocalIntentKind.NOTIFICATIONS, source = "whatsapp", unreadOnly = true)
        repeat(10) { QuestionStats(store).record(q, now) }
        val reloaded = QuestionStats(store)
        assertEquals(1, reloaded.habits(now).size)
        reloaded.markGreeted(now)
        assertEquals(now, QuestionStats(store).lastGreetedAt())
        reloaded.reset()
        assertTrue(QuestionStats(store).habits(now).isEmpty())
    }

    @Test fun logKeepsNewestFirstAndCapsSize() {
        val log = EngineLog(MemoryTextStore(), max = 3)
        (1..5).forEach { log.add(EngineLogEntry(it.toLong(), "q$it", "u", "fixed rules", it, "", "r\twith\ttabs", 5)) }
        val rows = log.entries()
        assertEquals(3, rows.size)
        assertEquals("q5", rows[0].question)
        assertEquals("r\twith\ttabs", rows[0].reply)
    }

    @Test fun offlineNotUnderstoodGivesExamples() {
        val text = SmallTalk.notUnderstood(en)
        assertTrue(text.contains("show missed calls today"))
        assertNotNull(SmallTalk.restyle("Hi! I'm here. You can chat", hi))
    }
}
