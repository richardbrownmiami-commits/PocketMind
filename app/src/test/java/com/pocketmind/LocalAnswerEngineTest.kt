package com.pocketmind

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.CallEntity
import com.pocketmind.data.NotificationEntity
import com.pocketmind.data.PocketMindDatabase
import com.pocketmind.data.SmsEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class LocalAnswerEngineTest {
    private lateinit var database: PocketMindDatabase
    private lateinit var engine: LocalAnswerEngine
    private val clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC)

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, PocketMindDatabase::class.java)
            .allowMainThreadQueries().build()
        engine = LocalAnswerEngine(ToolRegistry(database.dao(), clock), clock)
    }

    @After fun tearDown() { database.close() }

    @Test fun personalStatementsAndConversationDoNotTriggerLocalLookups() = runBlocking {
        listOf(
            "I missed a call yesterday.",
            "I wonder who called me.",
            "I'm worried because John hasn't called.",
            "Why do people keep calling me?",
            "Tell me about missed calls."
        ).forEach { text ->
            assertFalse("Must remain conversation: $text", engine.answer(text).handled)
            assertTrue(database.dao().recentToolLog().isEmpty())
        }
    }

    @Test fun clearNaturalLanguageRequestsAreHandledLocallyWithoutProvider() = runBlocking {
        seedCalls()
        val result = engine.answer("Any missed calls today?")
        assertTrue(result.handled)
        assertTrue(result.response!!.contains("1 missed call today: Alice"))
        assertTrue(database.dao().recentToolLog().any { it.toolName == "recent_calls" && it.succeeded })
    }

    @Test fun fiveRepresentativeNaturalLanguageRequestsReturnCorrectCapturedData() = runBlocking {
        seedCalls()
        val now = clock.millis()
        database.dao().insertSms(SmsEntity(address = "+15559001", contactName = "Bob",
            body = "Package delivery update.", receivedAt = now - 25 * 60 * 60 * 1000L))
        database.dao().insertSms(SmsEntity(address = "+15559002", contactName = "Maya",
            body = "The meeting starts at 3 PM.", receivedAt = now))
        database.dao().insertNotification(NotificationEntity(packageName = "com.test.gmail",
            appName = "Gmail", title = "Newest alert", body = "Latest update.", receivedAt = now))
        database.dao().insertNotification(NotificationEntity(packageName = "com.test.calendar",
            appName = "Calendar", title = "Older alert", body = "Earlier update.", receivedAt = now - 60_000L))

        val missed = engine.answer("Show my missed calls today.")
        assertTrue(missed.handled)
        assertTrue(missed.response!!.contains("Alice"))
        assertFalse(missed.response!!.contains("John"))

        val sender = engine.answer("Who texted me yesterday?")
        assertTrue(sender.handled)
        assertTrue(sender.response!!.contains("Bob"))
        assertFalse(sender.response!!.contains("Maya"))

        val search = engine.answer("Find SMS containing meeting.")
        assertTrue(search.handled)
        assertTrue(search.response!!.contains("meeting", ignoreCase = true))
        assertTrue(search.response!!.contains("Maya"))
        assertFalse(search.response!!.contains("Bob"))

        val latest = engine.answer("Show my latest notifications.")
        assertTrue(latest.handled)
        assertTrue(latest.response!!.contains("Newest alert"))
        assertFalse(latest.response!!.contains("Older alert"))

        val received = LocalQuestionParser().parse("How many calls did I receive this week?")
        assertEquals(LocalIntentKind.CALLS, received?.kind)
        assertEquals(LocalQueryAction.COUNT, received?.action)
        assertEquals("this week", received?.datePhrase)
        assertEquals(android.provider.CallLog.Calls.INCOMING_TYPE, received?.callType)
        val receivedAnswer = engine.answer("How many calls did I receive this week?")
        assertTrue("Expected incoming-call count, got: ${receivedAnswer.response}", receivedAnswer.handled)
        assertEquals("You have 1 call this week.", receivedAnswer.response)
    }
    @Test fun indirectReachRequestFindsMissedCallsUsingEarlierTodayAsToday() = runBlocking {
        seedCalls()
        val parsed = LocalQuestionParser().parse(
            "I want to know whether somebody tried reaching me earlier today"
        )
        assertEquals(LocalIntentKind.CALLS, parsed?.kind)
        assertEquals("today", parsed?.datePhrase)
        assertEquals(android.provider.CallLog.Calls.MISSED_TYPE, parsed?.callType)

        val result = engine.answer("I want to know whether somebody tried reaching me earlier today")
        assertTrue("Indirect retrieval request should be handled: ${result.response}", result.handled)
        assertTrue("Expected today's missed caller: ${result.response}", result.response!!.contains("Alice"))
        assertTrue(result.response!!.contains("missed call today"))
        assertTrue(database.dao().recentToolLog().any {
            it.toolName == "recent_calls" && it.succeeded
        })
    }

    @Test fun expandedEverydayWordingMapsToTypedLocalIntents() = runBlocking {
        val parser = LocalQuestionParser()
        val cases = listOf(
            "Was there any push notification today?" to LocalIntentKind.NOTIFICATIONS,
            "Show phone calls from Alice yesterday" to LocalIntentKind.CALLS,
            "How many texts did Bob send me?" to LocalIntentKind.SMS,
            "Show app alerts from Gmail today" to LocalIntentKind.NOTIFICATIONS,
            "I would like to know whether Alice texted me" to LocalIntentKind.SMS
        )
        cases.forEach { (question, expectedKind) ->
            val parsed = parser.parse(question)
            assertEquals("Wrong intent for: $question", expectedKind, parsed?.kind)
        }

        val phoneCalls = parser.parse("Show phone calls from Alice yesterday")
        assertEquals("alice", phoneCalls?.contact)
        assertEquals("yesterday", phoneCalls?.datePhrase)

        val textCount = parser.parse("How many texts did Bob send me?")
        assertEquals(LocalQueryAction.COUNT, textCount?.action)
        assertEquals("bob", textCount?.contact)

        val appAlerts = parser.parse("Show app alerts from Gmail today")
        assertEquals("gmail", appAlerts?.source)
        assertEquals("today", appAlerts?.datePhrase)

        val indirectSms = parser.parse("I would like to know whether Alice texted me")
        assertEquals("alice", indirectSms?.contact)

        seedCalls()
        val missed = parser.parse("Did Alice try to call me today?")
        assertEquals(android.provider.CallLog.Calls.MISSED_TYPE, missed?.callType)
        assertEquals("alice", missed?.contact)
        val result = engine.answer("Did Alice try to call me today?")
        assertTrue("Indirect missed-call wording should query local history: \${result.response}", result.handled)
        assertTrue(result.response!!.contains("Alice"))
    }

    @Test fun variedContactVerbFormsExtractThePersonWithoutBroadeningTheLookup() {
        val parser = LocalQuestionParser()
        val cases = listOf(
            "Did Alice try calling me today?" to "alice",
            "I want to know whether Alice has called me" to "alice",
            "Did Bob attempt to reach me yesterday?" to "bob",
            "Did Maya try to contact me last night?" to "maya"
        )
        cases.forEach { (question, expectedContact) ->
            val parsed = parser.parse(question)
            assertNotNull("Expected a local retrieval intent: $question", parsed)
            assertEquals("Wrong entity for: $question", LocalIntentKind.CALLS, parsed?.kind)
            assertEquals("Wrong contact for: $question", expectedContact, parsed?.contact)
        }
        assertNull("A personal statement must not trigger a lookup",
            parser.parse("Alice tried to call me yesterday."))
    }

    @Test fun callLookupExtractsContactAndDateAndDoesNotIncludeOtherDaysOrCallTypes() = runBlocking {
        seedCalls()
        val result = engine.answer("Did John call me today?")
        assertTrue(result.handled)
        assertTrue(result.response!!.contains("John"))
        assertFalse(result.response.contains("Alice"))
    }

    @Test fun followUpDateReusesPreviousLocalIntent() = runBlocking {
        seedCalls()
        val yesterday = engine.answer("Who called me yesterday?")
        assertTrue(yesterday.handled)
        val today = engine.answer("What about today?", yesterday.nextContext)
        assertTrue(today.handled)
        assertTrue(today.response!!.contains("Alice"))
        assertFalse(today.response.contains("Yesterday"))
    }

    @Test fun smsAndNotificationRequestsUseLocalCapturedRows() = runBlocking {
        val now = clock.millis()
        database.dao().insertSms(SmsEntity(address = "+15550002", contactName = "Bob",
            body = "Package arrives tomorrow.", receivedAt = now))
        database.dao().insertNotification(NotificationEntity(packageName = "com.example.mail",
            appName = "Mail", title = "Package update", body = "Shipped.", receivedAt = now))
        val sms = engine.answer("Read my latest SMS")
        assertTrue(sms.handled)
        assertTrue(sms.response!!.contains("Bob"))
        val notifications = engine.answer("What notifications did I get today?")
        assertTrue(notifications.handled)
        assertTrue(notifications.response!!.contains("Mail"))
    }

    @Test fun notificationLookupFiltersByAppAndUnreadState() = runBlocking {
        val now = clock.millis()
        database.dao().insertNotification(NotificationEntity(packageName = "com.google.android.gm",
            appName = "Gmail", title = "Unread mail", body = "New message.", receivedAt = now, isRead = false))
        database.dao().insertNotification(NotificationEntity(packageName = "com.google.android.gm",
            appName = "Gmail", title = "Already read", body = "Old message.", receivedAt = now - 1000L, isRead = true))
        database.dao().insertNotification(NotificationEntity(packageName = "com.example.chat",
            appName = "Chat", title = "Other app", body = "New chat.", receivedAt = now, isRead = false))
        val result = engine.answer("How many unread notifications from Gmail?")
        assertTrue(result.handled)
        assertTrue("Unexpected notification answer: ${result.response}", result.response!!.contains("1 unread notification"))
        assertFalse(result.response!!.contains("Already read"))
        val log = database.dao().recentToolLog(1).first()
        assertEquals("recent_notifications", log.toolName)
        val args = org.json.JSONObject(log.arguments)
        assertTrue(args.optString("app").equals("Gmail", ignoreCase = true))
        assertTrue(args.optBoolean("unread"))
        assertTrue(log.succeeded)
    }

    @Test fun smsContentSearchUsesLikeFallbackAndReturnsMatchingMessagesOnly() = runBlocking {
        val now = clock.millis()
        database.dao().insertSms(SmsEntity(address = "+15550002", contactName = "Bob",
            body = "Package delivery arrives tomorrow.", receivedAt = now))
        database.dao().insertSms(SmsEntity(address = "+15550003", contactName = "Alice",
            body = "Dinner plans for Friday.", receivedAt = now - 1000L))
        val parsed = LocalQuestionParser().parse("Search my SMS for package delivery")
        assertEquals(LocalQueryAction.SEARCH, parsed?.action)
        assertEquals("package delivery", parsed?.searchText)
        assertEquals(1, database.dao().filterSms(null, null, null, "package delivery", null).size)
        val result = engine.answer("Search my SMS for package delivery")
        assertTrue(result.handled)
        assertTrue("Unexpected SMS search answer: ${result.response}", result.response!!.contains("matching ‘package delivery’"))
        assertTrue(result.response!!.contains("Bob"))
        assertFalse(result.response!!.contains("Alice"))
        val log = database.dao().recentToolLog(1).first()
        assertEquals("recent_sms", log.toolName)
        assertTrue(log.succeeded)
        assertTrue(org.json.JSONObject(log.arguments).optString("q").contains("package"))
    }

    @Test fun arithmeticQuestionIsAnsweredLocally() = runBlocking {
        val result = engine.answer("What is 15% of 2400?")
        assertTrue(result.handled)
        assertEquals("The answer is 360.", result.response)
    }

    @Test fun twoHundredMockQuestionsExerciseRoutingAndGroundedAnswers() = runBlocking {
        seedCalls()
        val now = clock.millis()
        database.dao().insertSms(SmsEntity(address = "+15550002", contactName = "Bob",
            body = "Package arrives tomorrow.", receivedAt = now - 60 * 60 * 1000L))
        database.dao().insertSms(SmsEntity(address = "+15550002", contactName = "Bob",
            body = "Yesterday package update.", receivedAt = now - 24 * 60 * 60 * 1000L))
        database.dao().insertNotification(NotificationEntity(packageName = "com.google.android.gm",
            appName = "Gmail", title = "Package update", body = "Shipped.", receivedAt = now - 60 * 60 * 1000L))
        database.dao().insertNotification(NotificationEntity(packageName = "com.google.android.gm",
            appName = "Gmail", title = "Yesterday delivery update", body = "In transit.", receivedAt = now - 24 * 60 * 60 * 1000L))

        data class MockCase(val question: String, val expectedTool: String, val expectedAnswer: String)
        val commands = listOf(
            "Show my", "List my", "Check my", "Get my", "Fetch my",
            "Display my", "Read my", "Open my", "Please show my"
        )
        val calls = commands.flatMap { command ->
            listOf("calls", "call history", "call log", "recent calls").map {
                MockCase("$command $it", "recent_calls", "Alice")
            }
        } + listOf(
            MockCase("Who called me yesterday?", "recent_calls", "Yesterday"),
            MockCase("Did Alice call me today?", "recent_calls", "Alice"),
            MockCase("Show missed calls today", "recent_calls", "Alice"),
            MockCase("How many calls today?", "recent_calls", "2 calls")
        )
        val sms = commands.flatMap { command ->
            listOf("SMS", "texts", "text messages", "messages").map {
                MockCase("$command $it", "recent_sms", "Bob")
            }
        } + listOf(
            MockCase("Who texted me yesterday?", "recent_sms", "Bob"),
            MockCase("Did Bob text me today?", "recent_sms", "Bob"),
            MockCase("Show texts from Bob yesterday", "recent_sms", "Bob"),
            MockCase("How many SMS today?", "recent_sms", "1 text message")
        )
        val notifications = commands.flatMap { command ->
            listOf("notifications", "alerts", "recent notifications", "app notifications").map {
                MockCase("$command $it", "recent_notifications", "Gmail")
            }
        } + listOf(
            MockCase("Did I get notifications from Gmail yesterday?", "recent_notifications", "Gmail"),
            MockCase("Show notifications from Gmail today", "recent_notifications", "Gmail"),
            MockCase("How many alerts today?", "recent_notifications", "1 notification"),
            MockCase("Show latest notifications from Gmail", "recent_notifications", "Gmail")
        )
        val inbox = commands.flatMap { command ->
            listOf("inbox", "inbox summary", "inbox contents", "all inbox data").map {
                MockCase("$command $it", "inbox_summary", "calls")
            }
        } + listOf(
            MockCase("What's in my inbox?", "inbox_summary", "calls"),
            MockCase("How many items are in my inbox?", "inbox_summary", "calls"),
            MockCase("Show me messages and calls", "inbox_summary", "calls"),
            MockCase("Give me an inbox overview", "inbox_summary", "calls")
        )

        val positives = calls + sms + notifications + inbox
        val negatives = listOf(
            "What is a call log?", "What are call records?", "How do calls work?",
            "Who should I call?", "Should I call Alice?", "I missed a call yesterday.",
            "Tell me about call history.", "Explain missed calls.", "Can you explain calling?",
            "I need to call Alice.",
            "What is an SMS?", "What are text messages?", "How do text messages work?",
            "What should I text Bob?", "How can I send a message?", "I sent a text to Bob.",
            "Tell me about SMS.", "Explain text messaging.", "Can you explain SMS?",
            "I need to text Bob.",
            "What is a notification?", "What are alerts?", "How do notifications work?",
            "How can I turn off alerts?", "Should I enable notifications?",
            "I received a notification.", "Tell me about alerts.", "Explain notification access.",
            "Can you explain notifications?", "I need to change notification settings.",
            "What is an inbox?", "What are inboxes?", "How does an inbox work?",
            "How should I organize my inbox?", "Where can I find inbox settings?",
            "My inbox is empty.", "Tell me about inboxes.", "Explain inbox notifications.",
            "Can you explain the inbox?", "I need to clean my inbox."
        )
        val allQuestions = positives.map { it.question } + negatives
        assertEquals("Expected exactly 200 unique mock questions", 200, allQuestions.toSet().size)
        assertEquals(160, positives.size)
        assertEquals(40, negatives.size)

        val failures = mutableListOf<String>()
        positives.forEach { testCase ->
            val result = runCatching { engine.answer(testCase.question) }.getOrNull()
            if (result == null) {
                failures += "EXCEPTION: ${testCase.question}"
                return@forEach
            }
            if (!result.handled) {
                failures += "NOT ROUTED: ${testCase.question}"
                return@forEach
            }
            val log = database.dao().recentToolLog(1).firstOrNull()
            if (log == null) {
                failures += "NO TOOL LOG: ${testCase.question}"
                return@forEach
            }
            if (log.toolName != testCase.expectedTool || !log.succeeded) {
                failures += "WRONG/FAILED TOOL: ${testCase.question}; expected=${testCase.expectedTool}; actual=${log.toolName}; succeeded=${log.succeeded}"
            }
            if (result.response.isNullOrBlank() || !result.response.contains(testCase.expectedAnswer, ignoreCase = true)) {
                failures += "UNGROUNDED ANSWER: ${testCase.question}; expected text=${testCase.expectedAnswer}; actual=${result.response}"
            }
        }

        val toolCallsBeforeNegatives = database.dao().recentToolLog(1000).size
        negatives.forEach { question ->
            val result = runCatching { engine.answer(question) }.getOrNull()
            if (result == null || result.handled) failures += "FALSE POSITIVE ROUTE: $question"
        }
        val toolCallsAfterNegatives = database.dao().recentToolLog(1000).size
        if (toolCallsAfterNegatives != toolCallsBeforeNegatives) {
            failures += "CONVERSATION QUESTIONS TRIGGERED DB TOOLS: before=$toolCallsBeforeNegatives after=$toolCallsAfterNegatives"
        }
        assertTrue(
            "Mock-question regression failures (${failures.size}):\n" + failures.joinToString("\n"),
            failures.isEmpty()
        )
    }



    @Test fun humanStyleQuestionsQueryPopulatedRoomDataAndReturnGroundedTotals() = runBlocking {
        val now = clock.millis()
        repeat(36) { i ->
            database.dao().insertSms(SmsEntity(
                address = "+1555000" + i.toString().padStart(2, '0'),
                contactName = listOf("Alice", "Bob", "John", "Maya")[i % 4],
                body = "Fixture message $i", receivedAt = now - i * 10 * 60_000L,
                isRead = i % 4 != 0
            ))
        }
        repeat(48) { i ->
            val app = listOf("Gmail", "WhatsApp", "Calendar", "Bank")[i % 4]
            database.dao().insertNotification(NotificationEntity(
                packageName = "com.test." + app.lowercase(), appName = app,
                title = "Fixture alert $i", body = "Test body",
                receivedAt = now - i * 10 * 60_000L, isRead = i % 4 != 0
            ))
        }
        repeat(30) { i ->
            database.dao().insertCall(CallEntity(
                number = "+1666000$i", contactName = listOf("Alice", "Bob", "John")[i % 3],
                date = now - i * 15 * 60_000L, durationSeconds = if (i % 3 == 0) 0 else 45,
                callType = if (i % 3 == 0) android.provider.CallLog.Calls.MISSED_TYPE else android.provider.CallLog.Calls.INCOMING_TYPE
            ))
        }
        val cases = listOf(
            Triple("How many text messages have I got?", "recent_sms", "36 text messages"),
            Triple("How many unread SMS do I have?", "recent_sms", "9 unread text messages"),
            Triple("How many notifications in the last 3 hours?", "recent_notifications", "19 notifications"),
            Triple("How many unread notifications?", "recent_notifications", "12 unread notifications"),
            Triple("How many calls did I get in the last 2 hours?", "recent_calls", "9 calls")
        )
        val failures = mutableListOf<String>()
        for ((question, tool, expected) in cases) {
            val result = engine.answer(question)
            if (!result.handled || result.response?.contains(expected, true) != true) {
                failures += "$question => ${result.response} (expected $expected)"
            }
            val log = database.dao().recentToolLog(1).firstOrNull()
            if (log?.toolName != tool || log.succeeded != true) failures += "$question => wrong tool log: $log"
            if (question.contains("unread", true) && !org.json.JSONObject(log?.arguments ?: "{}").optBoolean("unread")) {
                failures += "$question => unread filter missing from SQL tool arguments"
            }
        }
        assertTrue("Human-style populated Room failures:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    // Executed by the existing Build and test workflow through :app:testDebugUnitTest.
    @Test fun oneThousandNaturalLanguageDatabaseQuestionsAreCheckedAgainstFakeRoomData() = runBlocking {
        val now = clock.millis()

        // Fully synthetic Room fixtures split between today and yesterday.
        database.dao().insertCall(CallEntity(
            number = "+15551001", contactName = "Alice", date = now - 10 * 60_000L,
            durationSeconds = 0, callType = android.provider.CallLog.Calls.MISSED_TYPE
        ))
        database.dao().insertCall(CallEntity(
            number = "+15551002", contactName = "John", date = now - 25 * 60 * 60_000L,
            durationSeconds = 75, callType = android.provider.CallLog.Calls.INCOMING_TYPE
        ))
        database.dao().insertSms(SmsEntity(
            address = "+15552001", contactName = "Bob", body = "Package delivery is arriving today.",
            receivedAt = now - 10 * 60_000L, isRead = false
        ))
        database.dao().insertSms(SmsEntity(
            address = "+15552002", contactName = "Alice", body = "Yesterday's appointment is confirmed.",
            receivedAt = now - 25 * 60 * 60_000L, isRead = true
        ))
        database.dao().insertNotification(NotificationEntity(
            packageName = "com.test.gmail", appName = "Gmail", title = "New package update",
            body = "Your parcel is on its way.", receivedAt = now - 10 * 60_000L, isRead = false
        ))
        database.dao().insertNotification(NotificationEntity(
            packageName = "com.test.whatsapp", appName = "WhatsApp", title = "Yesterday's message",
            body = "See you tomorrow.", receivedAt = now - 25 * 60 * 60_000L, isRead = true
        ))

        var clockTick = 0L
        val orderedClock = object : Clock() {
            override fun getZone(): java.time.ZoneId = ZoneOffset.UTC
            override fun withZone(zone: java.time.ZoneId): Clock = this
            override fun instant(): Instant = Instant.ofEpochMilli(now + clockTick++)
        }
        val questionEngine = LocalAnswerEngine(ToolRegistry(database.dao(), orderedClock), orderedClock)

        data class QuestionCase(val question: String, val tool: String, val expected: String)
        val commands = listOf(
            "Show my", "List my", "Check my", "Get my", "Fetch my",
            "Display my", "Read my", "Open my", "Please show my", "Retrieve my"
        )
        val dateVariants = listOf("today", "yesterday", "last hour", "this week", "this month")
        val cases = mutableListOf<QuestionCase>()

        val callNouns = listOf("calls", "call history", "call log", "phone calls", "recent calls")
        commands.forEach { command ->
            callNouns.forEach { noun ->
                dateVariants.forEach { date ->
                    val bothDays = date == "this week" || date == "this month"
                    val expected = if (bothDays) "2 calls|Alice|John" else if (date == "yesterday") "1 call|John" else "1 call|Alice"
                    cases += QuestionCase("$command $noun $date", "recent_calls", expected)
                }
            }
        }

        val smsNouns = listOf("SMS", "texts", "text messages", "messages", "recent texts")
        commands.forEach { command ->
            smsNouns.forEach { noun ->
                dateVariants.forEach { date ->
                    val bothDays = date == "this week" || date == "this month"
                    val expected = if (bothDays) "2 text messages|Bob|Alice|Package delivery|Yesterday's appointment"
                        else if (date == "yesterday") "1 text message|Alice|Yesterday's appointment"
                        else "1 text message|Bob|Package delivery"
                    cases += QuestionCase("$command $noun $date", "recent_sms", expected)
                }
            }
        }

        val notificationNouns = listOf(
            "notifications", "alerts", "recent notifications", "app notifications", "phone alerts"
        )
        commands.forEach { command ->
            notificationNouns.forEach { noun ->
                dateVariants.forEach { date ->
                    val bothDays = date == "this week" || date == "this month"
                    val expected = if (bothDays) "2 notifications|Gmail|WhatsApp|New package update|Yesterday's message"
                        else if (date == "yesterday") "1 notification|WhatsApp|Yesterday's message"
                        else "1 notification|Gmail|New package update"
                    cases += QuestionCase("$command $noun $date", "recent_notifications", expected)
                }
            }
        }

        // Inbox summary is currently an all-time aggregate; do not imply date filtering.
        val inboxNouns = listOf(
            "inbox", "inbox summary", "inbox contents", "all inbox data", "messages and calls"
        )
        val inboxEndings = listOf("please", "for me", "right now", "at the moment", "overall")
        commands.forEach { command ->
            inboxNouns.forEach { noun ->
                inboxEndings.forEach { ending ->
                    cases += QuestionCase("$command $noun $ending", "inbox_summary", "2 calls, 2 text messages")
                }
            }
        }

        // Multiply every semantically distinct base query across natural polite/context endings.
        // Every generated prompt still traverses LocalAnswerEngine, reads Room, and verifies the
        // actual response plus the exact tool execution recorded by the database.
        val endings = listOf(
            "", " please", " for me", " please for me", " when you can",
            " if possible", " on my phone", " right now please", " thanks", " for my records"
        )
        val baseCases = cases.toList()
        cases.clear()
        baseCases.forEach { base ->
            endings.forEach { ending -> cases += base.copy(question = base.question + ending) }
        }

        assertEquals("The generated regression corpus must contain exactly 10,000 questions", 10000, cases.size)
        assertEquals("Every generated question must be unique", 10000, cases.map { it.question }.toSet().size)

        val failures = mutableListOf<String>()
        cases.forEachIndexed { index, questionCase ->
            val result = runCatching { questionEngine.answer(questionCase.question) }.getOrNull()
            if (result == null) {
                failures += "#${index + 1} EXCEPTION: ${questionCase.question}"
                return@forEachIndexed
            }
            if (!result.handled) {
                failures += "#${index + 1} NOT ROUTED: ${questionCase.question}"
                return@forEachIndexed
            }
            val expectedParts = questionCase.expected.split("|")
            if (result.response.isNullOrBlank() ||
                expectedParts.any { !result.response.contains(it, ignoreCase = true) }
            ) {
                failures += "#${index + 1} WRONG ANSWER: ${questionCase.question}; expected all of=${expectedParts}; actual=${result.response}"
            }
            val log = database.dao().recentToolLog(1).firstOrNull()
            if (log?.toolName != questionCase.tool || log.succeeded != true) {
                failures += "#${index + 1} WRONG DB QUERY: ${questionCase.question}; expected=${questionCase.tool}; actual=$log"
            }
        }

        assertTrue(
            "Natural-language DB regression failures (${failures.size} of ${cases.size}):\n" +
                failures.take(100).joinToString("\n"),
            failures.isEmpty()
        )
    }

    @Test fun inboxSummaryAppliesDateRangeToEveryCategoryAndUnreadCount() = runBlocking {
        val now = clock.millis()
        database.dao().insertCall(CallEntity(number = "+15553001", contactName = "Today Caller",
            date = now - 10 * 60_000L, durationSeconds = 0, callType = android.provider.CallLog.Calls.MISSED_TYPE))
        database.dao().insertCall(CallEntity(number = "+15553002", contactName = "Yesterday Caller",
            date = now - 25 * 60 * 60_000L, durationSeconds = 30, callType = android.provider.CallLog.Calls.INCOMING_TYPE))
        database.dao().insertSms(SmsEntity(address = "+15554001", contactName = "Today Sender",
            body = "Today text", receivedAt = now - 10 * 60_000L, isRead = false))
        database.dao().insertSms(SmsEntity(address = "+15554002", contactName = "Yesterday Sender",
            body = "Yesterday text", receivedAt = now - 25 * 60 * 60_000L, isRead = true))
        database.dao().insertNotification(NotificationEntity(packageName = "com.test.today", appName = "Today App",
            title = "Today alert", body = "Today body", receivedAt = now - 10 * 60_000L, isRead = false))
        database.dao().insertNotification(NotificationEntity(packageName = "com.test.yesterday", appName = "Yesterday App",
            title = "Yesterday alert", body = "Yesterday body", receivedAt = now - 25 * 60 * 60_000L, isRead = true))

        val today = engine.answer("Show my inbox today")
        assertTrue(today.handled)
        assertTrue(today.response!!.contains("1 call"))
        assertTrue(today.response!!.contains("1 text message (1 unread)"))
        assertTrue(today.response!!.contains("1 notification (1 unread)"))

        val yesterday = engine.answer("Show my inbox yesterday")
        assertTrue(yesterday.handled)
        assertTrue(yesterday.response!!.contains("1 call"))
        assertTrue(yesterday.response!!.contains("1 text message (0 unread)"))
        assertTrue(yesterday.response!!.contains("1 notification (0 unread)"))
    }

    @Test fun listAnswersShowEveryReturnedRecordAndDiscloseTheTwentyItemLimit() = runBlocking {
        val now = clock.millis()
        repeat(22) { index ->
            database.dao().insertCall(CallEntity(
                number = "+15555${index.toString().padStart(4, '0')}", contactName = "Caller$index",
                date = now - index * 1000L, durationSeconds = 10,
                callType = android.provider.CallLog.Calls.INCOMING_TYPE
            ))
            database.dao().insertSms(SmsEntity(
                address = "+15556${index.toString().padStart(4, '0')}", contactName = "Sender$index",
                body = "Message body $index", receivedAt = now - index * 1000L
            ))
            database.dao().insertNotification(NotificationEntity(
                packageName = "com.test.app$index", appName = "App$index", title = "Title $index",
                body = "Notification body $index", receivedAt = now - index * 1000L
            ))
        }

        val calls = engine.answer("Show my calls")
        assertTrue(calls.response!!.contains("22 calls"))
        assertTrue(calls.response!!.contains("Caller0"))
        assertTrue(calls.response!!.contains("Caller19"))
        assertTrue(calls.response!!.contains("Showing 20 of 22"))

        val sms = engine.answer("Show my messages")
        assertTrue(sms.response!!.contains("22 text messages"))
        assertTrue(sms.response!!.contains("Sender0"))
        assertTrue(sms.response!!.contains("Sender19"))
        assertTrue(sms.response!!.contains("Showing 20 of 22"))

        val notifications = engine.answer("Show my notifications")
        assertTrue(notifications.response!!.contains("22 notifications"))
        assertTrue(notifications.response!!.contains("App0"))
        assertTrue(notifications.response!!.contains("App19"))
        assertTrue(notifications.response!!.contains("Showing 20 of 22"))
    }


    @Test fun latestRequestsReturnOnlyTheNewestMatchingRecord() = runBlocking {
        val now = clock.millis()
        database.dao().insertCall(CallEntity(number = "+15557001", contactName = "Older Caller",
            date = now - 60_000L, durationSeconds = 20,
            callType = android.provider.CallLog.Calls.INCOMING_TYPE))
        database.dao().insertCall(CallEntity(number = "+15557002", contactName = "Newest Caller",
            date = now, durationSeconds = 10,
            callType = android.provider.CallLog.Calls.INCOMING_TYPE))
        database.dao().insertSms(SmsEntity(address = "+15557003", contactName = "Older Sender",
            body = "Older message", receivedAt = now - 60_000L))
        database.dao().insertSms(SmsEntity(address = "+15557004", contactName = "Newest Sender",
            body = "Newest message", receivedAt = now))
        database.dao().insertNotification(NotificationEntity(packageName = "com.test.old",
            appName = "Old App", title = "Older alert", body = "Old", receivedAt = now - 60_000L))
        database.dao().insertNotification(NotificationEntity(packageName = "com.test.new",
            appName = "New App", title = "Newest alert", body = "New", receivedAt = now))

        val calls = engine.answer("Show my latest calls")
        assertTrue(calls.handled)
        assertTrue(calls.response!!.contains("Newest Caller"))
        assertFalse(calls.response!!.contains("Older Caller"))
        assertEquals(1, org.json.JSONObject(database.dao().recentToolLog(1).first().arguments).getInt("limit"))

        val sms = engine.answer("Read my latest messages")
        assertTrue(sms.handled)
        assertTrue(sms.response!!.contains("Newest Sender"))
        assertFalse(sms.response!!.contains("Older Sender"))
        assertEquals(1, org.json.JSONObject(database.dao().recentToolLog(1).first().arguments).getInt("limit"))

        val notifications = engine.answer("Show my latest notifications")
        assertTrue(notifications.handled)
        assertTrue(notifications.response!!.contains("Newest alert"))
        assertFalse(notifications.response!!.contains("Older alert"))
        assertEquals(1, org.json.JSONObject(database.dao().recentToolLog(1).first().arguments).getInt("limit"))
    }

    @Test fun findWithoutSearchTermsMeansListRatherThanAnInvalidContentSearch() = runBlocking {
        val now = clock.millis()
        database.dao().insertSms(SmsEntity(address = "+15558001", contactName = "Alice",
            body = "A normal message", receivedAt = now))
        val parser = LocalQuestionParser()
        assertEquals(LocalQueryAction.LIST, parser.parse("Find my SMS")?.action)
        assertEquals(LocalQueryAction.LIST, parser.parse("Find my calls")?.action)
        assertEquals(LocalQueryAction.LIST, parser.parse("Find my notifications")?.action)
        assertEquals(LocalQueryAction.LATEST, parser.parse("Show my last call")?.action)
        assertEquals(LocalQueryAction.LATEST, parser.parse("Show my last text")?.action)
        val result = engine.answer("Find my SMS")
        assertTrue(result.handled)
        assertTrue(result.response!!.contains("Alice"))
    }

    @Test fun parserKeepsLongestDatePhraseInsteadOfMatchingItsSuffix() {
        val parsed = LocalQuestionParser().parse("Show my messages from the day before yesterday")
        assertNotNull(parsed)
        assertEquals(LocalIntentKind.SMS, parsed!!.kind)
        assertEquals("day before yesterday", parsed.datePhrase)
        assertEquals(
            LocalTimeParser.parse("day before yesterday", clock),
            LocalTimeParser.parse(parsed.datePhrase!!, clock)
        )
    }

    @Test fun relativeDurationAndEarlierTodayFollowUpsReuseThePreviousIntent() {
        val parser = LocalQuestionParser()
        val previous = LocalIntent(LocalIntentKind.CALLS, datePhrase = "yesterday")
        val cases = listOf(
            "What about last hour?" to "last hour",
            "And past hour?" to "past hour",
            "What about past 3 days?" to "past 3 days",
            "Since last 30 minutes?" to "last 30 minutes",
            "What about earlier today?" to "earlier today"
        )
        cases.forEach { (question, expectedDate) ->
            val parsed = parser.parse(question, previous)
            assertEquals("Follow-up should retain the previous entity: $question",
                LocalIntentKind.CALLS, parsed?.kind)
            assertEquals("Wrong follow-up date for: $question", expectedDate, parsed?.datePhrase)
        }
    }

    @Test fun expandedQuestionPipelineTimeRangesAreSupported() {
        val startOfDay = LocalTimeParser.parse("since morning", clock)
        assertEquals(Instant.parse("2026-12-04T06:00:00Z").toEpochMilli(), startOfDay.startMillis)
        assertEquals(clock.millis(), startOfDay.endMillis)

        val sinceNoon = LocalTimeParser.parse("since noon", clock)
        assertEquals(Instant.parse("2026-12-04T12:00:00Z").toEpochMilli(), sinceNoon.startMillis)
        assertEquals(clock.millis(), sinceNoon.endMillis)

        val thisWeek = LocalTimeParser.parse("this week", clock)
        assertEquals(Instant.parse("2026-11-30T00:00:00Z").toEpochMilli(), thisWeek.startMillis)
        assertEquals(clock.millis(), thisWeek.endMillis)

        val twoDaysAgo = LocalTimeParser.parse("day before yesterday", clock)
        assertEquals(Instant.parse("2026-12-02T00:00:00Z").toEpochMilli(), twoDaysAgo.startMillis)

        val pastThreeDays = LocalTimeParser.parse("past 3 days", clock)
        assertEquals(Instant.parse("2026-12-01T12:00:00Z").toEpochMilli(), pastThreeDays.startMillis)
        assertEquals(clock.millis(), pastThreeDays.endMillis)

        val parsedDuration = LocalQuestionParser().parse("Show my messages from the past 3 days")
        assertEquals("past 3 days", parsedDuration?.datePhrase)

        val previous = LocalIntent(LocalIntentKind.SMS, datePhrase = "yesterday")
        assertEquals("yesterday morning", LocalQuestionParser().parse("What about yesterday morning?", previous)?.datePhrase)

        val yesterdayMorning = LocalTimeParser.parse("yesterday morning", clock)
        assertEquals(Instant.parse("2026-12-03T06:00:00Z").toEpochMilli(), yesterdayMorning.startMillis)
        assertEquals(Instant.parse("2026-12-03T11:59:59.999Z").toEpochMilli(), yesterdayMorning.endMillis)

        val lastMonth = LocalTimeParser.parse("last month", clock)
        assertEquals(Instant.parse("2026-11-01T00:00:00Z").toEpochMilli(), lastMonth.startMillis)
        assertEquals(Instant.parse("2026-11-30T23:59:59.999Z").toEpochMilli(), lastMonth.endMillis)

        val thisMonth = LocalTimeParser.parse("this month", clock)
        assertEquals(Instant.parse("2026-12-01T00:00:00Z").toEpochMilli(), thisMonth.startMillis)
        assertEquals(clock.millis(), thisMonth.endMillis)

        val thisEvening = LocalTimeParser.parse("this evening", clock)
        assertEquals(Instant.parse("2026-12-04T18:00:00Z").toEpochMilli(), thisEvening.startMillis)
        assertEquals(Instant.parse("2026-12-04T23:59:59.999Z").toEpochMilli(), thisEvening.endMillis)

        listOf("yesterday morning", "last month", "this month").forEach { phrase ->
            val parsed = LocalQuestionParser().parse("Show my messages from $phrase")
            assertEquals("Date phrase should route: $phrase", phrase, parsed?.datePhrase)
        }
    }

    @Test fun notificationCountUsesDatabaseTotalNotOnlyDisplayedRows() = runBlocking {
        val now = clock.millis()
        repeat(25) { index ->
            database.dao().insertNotification(NotificationEntity(
                packageName = "com.test.mail",
                appName = "Mail",
                title = "Fixture $index",
                body = "Notification body",
                receivedAt = now - index * 1000L
            ))
        }
        val result = engine.answer("How many notifications?")
        assertTrue(result.handled)
        assertTrue("Must report all 25 rows, not the 20-row display cap: ${result.response}", result.response!!.contains("25 notifications"))
    }

    @Test fun additionalConversationalRetrievalPhrasingsRouteToTheCorrectLocalEntity() {
        val parser = LocalQuestionParser()
        val cases = listOf(
            "Can you tell me who called me?" to LocalIntentKind.CALLS,
            "Could you let me know who texted me yesterday?" to LocalIntentKind.SMS,
            "Tell me who called yesterday." to LocalIntentKind.CALLS,
            "I'd like to see my missed calls." to LocalIntentKind.CALLS,
            "I need to know who texted me." to LocalIntentKind.SMS,
            "Can you tell me if Alice called today?" to LocalIntentKind.CALLS,
            "What calls did I miss yesterday?" to LocalIntentKind.CALLS,
            "Show unread texts from Bob." to LocalIntentKind.SMS,
            "Show notifications from WhatsApp yesterday." to LocalIntentKind.NOTIFICATIONS,
            "Find texts about invoice." to LocalIntentKind.SMS
        )
        cases.forEach { (question, expectedKind) ->
            val parsed = parser.parse(question)
            assertEquals("Wrong routing for: $question", expectedKind, parsed?.kind)
        }
        assertEquals("alice", parser.parse("Can you tell me if Alice called today?")?.contact)
        assertTrue(parser.parse("Show unread texts from Bob.")!!.unreadOnly)
        assertEquals("WhatsApp", parser.parse("Show notifications from WhatsApp yesterday.")?.source)
        assertEquals(LocalQueryAction.SEARCH, parser.parse("Find texts about invoice.")?.action)

        listOf(
            "Can you tell me how calls work?",
            "I'd like to know how SMS works.",
            "I need to call Alice."
        ).forEach { question ->
            assertNull("Non-retrieval wording must not query local data: $question", parser.parse(question))
        }
    }

    @Test fun ordinarySocialConversationGetsOfflineReplyWithoutDataIntent() {
        val parser = LocalQuestionParser()
        listOf("Hey!", "How are you?", "Thanks", "What can you do?", "Good night").forEach { question ->
            assertNotNull("Offline reply missing: $question", LocalConversationResponder.reply(question))
            assertNull("Conversation must not become a data query: $question", parser.parse(question))
        }
    }

    private suspend fun seedCalls() {
        val now = clock.millis()
        database.dao().insertCall(CallEntity(number = "+15550001", contactName = "Alice",
            date = now - 60 * 60 * 1000L, durationSeconds = 0,
            callType = android.provider.CallLog.Calls.MISSED_TYPE))
        database.dao().insertCall(CallEntity(number = "+15550002", contactName = "John",
            date = now - 2 * 60 * 60 * 1000L, durationSeconds = 60,
            callType = android.provider.CallLog.Calls.INCOMING_TYPE))
        database.dao().insertCall(CallEntity(number = "+15550003", contactName = "Yesterday",
            date = now - 24 * 60 * 60 * 1000L, durationSeconds = 0,
            callType = android.provider.CallLog.Calls.MISSED_TYPE))
    }
}
