package com.pocketmind.reply

import java.util.Locale
import kotlin.random.Random

enum class ReplyLanguage { ENGLISH, HINGLISH }

/** How the user seems to feel, read from fixed words only. */
enum class Mood { NEUTRAL, ANGRY, SAD, WORRIED, URGENT, HAPPY }

object MoodReader {
    private fun r(words: String) = Regex("(?<![\\p{L}])($words)(?![\\p{L}])", RegexOption.IGNORE_CASE)
    private val ANGRY = r("stupid|useless|idiot|dumb|wtf|damn|hell|rubbish|nonsense|worst|hate|annoying|irritating|pathetic|bakwas|bakwaas|bekar|bekaar|pagal|ullu|ghatiya|faltu|bewakoof|kya bakwas|not working again|still not working|again wrong|wrong again|kaam nahi kar raha|kuch kaam ka nahi")
    private val SAD = r("sad|tired|exhausted|stressed|stress|depressed|upset|lonely|crying|bad day|not feeling well|feeling low|dukhi|udaas|udas|thak gaya|thak gayi|thaka hua|thaki hui|pareshan|mann nahi|mood off|tension mein")
    private val WORRIED = r("worried|worry|scared|afraid|nervous|anxious|panic|hope nothing|dar lag|darr|chinta|fikar|fikr|kuch hua kya|kuch galat")
    private val URGENT = r("urgent|urgently|asap|quick|quickly|fast|hurry|jaldi|jldi|turant|immediately|right now|abhi ke abhi")
    private val HAPPY = r("thanks|thank you|thank u|thx|ty|great|awesome|amazing|love it|nice|good job|well done|perfect|wow|shukriya|dhanyavad|dhanyawad|badhiya|badiya|mast|zabardast|superb")
    private val NOT_SHOUTING = setOf("SMS", "OTP", "YES", "UNDO", "UPI", "HDFC", "ICICI", "SBI", "AXIS", "EMI", "NEFT", "IMPS", "ATM", "PIN", "SIM", "USD", "INR", "APK")

    fun read(text: String): Mood {
        val t = text.trim()
        val shouting = Regex("\\b[A-Z]{4,}\\b").findAll(t).count { it.value !in NOT_SHOUTING } >= 2 || Regex("[!?]{3,}").containsMatchIn(t)
        return when {
            ANGRY.containsMatchIn(t) || shouting -> Mood.ANGRY
            SAD.containsMatchIn(t) -> Mood.SAD
            WORRIED.containsMatchIn(t) -> Mood.WORRIED
            URGENT.containsMatchIn(t) -> Mood.URGENT
            HAPPY.containsMatchIn(t) || Regex("[😊🙂😀😄❤👍🙏]").containsMatchIn(t) -> Mood.HAPPY
            else -> Mood.NEUTRAL
        }
    }
}

/**
 * Picks one wording out of several and never repeats the last two it used for the same kind of answer, so asking
 * the same thing two or three times sounds different. Facts are filled in by the caller and never change.
 * [fixed] always picks the first wording in English: used by tests and the Diagnostics self-test.
 */
class ReplyVariety(private val random: Random = Random.Default, val fixed: Boolean = false) {
    private val recent = HashMap<String, ArrayDeque<Int>>()

    @Synchronized
    fun pick(key: String, options: List<String>): String {
        if (options.isEmpty()) return ""
        if (fixed || options.size == 1) return options[0]
        val used = recent.getOrPut(key) { ArrayDeque() }
        val keep = minOf(2, options.size - 1)
        val free = options.indices.filter { it !in used }.ifEmpty { options.indices.toList() }
        val i = free[random.nextInt(free.size)]
        used.addLast(i); while (used.size > keep) used.removeFirst()
        return options[i]
    }

    fun chance(percent: Int): Boolean = !fixed && random.nextInt(100) < percent
}

/** The wording choices for one reply: language and the user's mood. */
class Phrasing(val variety: ReplyVariety, val language: ReplyLanguage = ReplyLanguage.ENGLISH, val mood: Mood = Mood.NEUTRAL) {
    val hinglish: Boolean get() = language == ReplyLanguage.HINGLISH

    /** English or Hinglish wordings for [key], one picked without repeating recent ones. */
    fun pick(key: String, english: List<String>, hinglishOptions: List<String> = emptyList()): String =
        if (hinglish && hinglishOptions.isNotEmpty()) variety.pick("$key.hi", hinglishOptions) else variety.pick("$key.en", english)

    /** A first line that matches the user's mood: sorry when angry, caring when sad or worried, quick when in a hurry. */
    fun moodOpener(): String? = when (mood) {
        Mood.NEUTRAL -> null
        Mood.ANGRY -> pick("mood.angry",
            listOf("Sorry about that. Here it is, straight:", "My bad, let me get this right:", "Sorry for the trouble. Here you go:", "I hear you. No fuss, here's the answer:"),
            listOf("Sorry yaar, galti meri. Ye raha:", "Samajh gaya, gussa mat karo. Seedha jawab:", "Maaf karna. Ye lo:", "Theek hai, bina ghuma-phira ke:"))
        Mood.SAD -> pick("mood.sad",
            listOf("Take it easy, I've got this.", "Hope you're okay. Here's what I found:", "No stress, one thing at a time:", "Go easy on yourself today. Here it is:"),
            listOf("Tension mat lo, main dekh leta hoon.", "Aap theek ho na? Ye raha:", "Aaram se, main hoon na:", "Fikar mat karo, ek-ek karke dekhte hain:"))
        Mood.WORRIED -> pick("mood.worried",
            listOf("Don't worry, let's check:", "Let's look calmly:", "It's okay, here's what's there:"),
            listOf("Fikar mat karo, dekhte hain:", "Chinta mat karo, ye raha:", "Sab theek hai, dekho:"))
        Mood.URGENT -> pick("mood.urgent", listOf("Quick answer:", "Right away:", "Here, fast:"), listOf("Jaldi se:", "Turant:", "Ye lo, fatafat:"))
        Mood.HAPPY -> pick("mood.happy", listOf("Happy to help!", "Glad that helps!", "Nice!"), listOf("Khushi hui!", "Badhiya!", "Mast!"))
    }

    companion object {
        /** Exact first wordings in English, no mood: tests and the self-test. */
        val FIXED = Phrasing(ReplyVariety(fixed = true))

        /**
         * [setting] is "english", "hinglish" or "mix". In mix, a Hinglish question mostly gets a Hinglish answer
         * and an English one now and then gets Hinglish too.
         */
        fun choose(setting: String, userWroteHinglish: Boolean, variety: ReplyVariety): ReplyLanguage = when (setting.lowercase(Locale.ROOT)) {
            "english" -> ReplyLanguage.ENGLISH
            "hinglish" -> ReplyLanguage.HINGLISH
            else -> if (variety.chance(if (userWroteHinglish) 80 else 20)) ReplyLanguage.HINGLISH else ReplyLanguage.ENGLISH
        }
    }
}
