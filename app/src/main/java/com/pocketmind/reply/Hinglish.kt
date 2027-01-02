package com.pocketmind.reply

import java.util.Locale

/**
 * Turns common Hinglish (Hindi written in English letters) into the plain English PocketMind's fixed question
 * rules already understand: "aaj ke messages dikhao" → "show sms today", "kal kitne miss call aaye" →
 * "check how many missed calls yesterday". Fixed word lists only, no AI. A message with no Hinglish words is
 * left exactly as it is. Alarm/reminder sentences are left untouched, so the reminder flow sees the user's words.
 */
object Hinglish {
    data class Result(val text: String, val isHinglish: Boolean)

    /** Words that are clearly Hindi (none of them is also a common English word). */
    private val MARKERS = setOf(
        "dikhao", "dikha", "dikhado", "dikhaao", "dikhana", "batao", "bata", "batado", "btao", "bataao", "batana", "sunao", "padho", "padh",
        "dekho", "dekhna", "karo", "kariye", "kijiye", "aaj", "aj", "kal", "parso", "parson", "abhi", "kitne", "kitna", "kitni", "kisne", "kiska", "kiski",
        "kiske", "kaun", "kon", "kab", "kya", "kyaa", "hai", "hain", "hy", "tha", "thi", "aaya", "aaye", "aayi", "aya", "aye", "ayi", "aai", "kiya", "kiye", "kia",
        "hua", "hue", "mujhe", "mujhko", "mera", "mere", "meri", "maine", "humne", "baje", "subah", "shaam", "sham", "raat", "dopahar", "yaad", "wala", "wale",
        "wali", "nahi", "nahin", "nai", "uthaya", "uthayi", "utha", "kaata", "kata", "kaat", "laga", "lagao", "lagado", "sab", "saare", "sare", "pichle", "pichhle",
        "ghante", "ghanta", "hafte", "hafta", "mahine", "kisko", "kisse", "ne", "papa", "pappa", "mummy", "mumma", "mummi", "bhaiya", "didi", "chacha", "chachi", "nani", "dadi", "biwi", "namaste", "namaskar", "shukriya", "dhanyavad", "dhanyawad", "ka", "ki", "ke", "ko", "se", "mein", "mai", "par", "pe", "aur", "bhi", "koi", "kuch", "kitno", "konsa"
    )
    /** One of these alone is not enough ("ka", "se", "par" also turn up in names and English). */
    private val WEAK = setOf("ka", "ki", "ke", "ko", "se", "mein", "mai", "par", "pe", "aur", "bhi", "koi", "kuch", "hai", "sab", "kal", "tha", "thi")

    private val SHOW_VERBS = Regex("\\b(dikhao|dikha do|dikhado|dikhaao|dikha|dikhana|dekho|dekhna|check karo|check kar do|check kariye|check kijiye|chek karo|batao|bata do|batado|btao|bataao|bata|batana)\\b")
    private val READ_VERBS = Regex("\\b(sunao|padh ke sunao|padh do|padho|padh)\\b")
    private val QUESTION = Regex("\\b(kitne|kitna|kitni|kitno|kisne|kisko|kisse|kiska|kiski|kiske|kaun|kon|kab|konsa)\\b|\\bkya\\s*[?]*\\s*$")
    private val DATA_WORD = Regex("\\b(calls?|called|sms|smses|texts?|notifications?|notifs?|notes?|memory|alarms?|reminders?|messages?|msgs?|msg)\\b")
    private val CHAT_APPS = Regex("\\b(whatsapp|whats app|telegram|instagram|insta|messenger|signal|facebook|fb|snapchat|gmail)\\b")
    private val REMIND = Regex("\\b(alarm|alarms|reminder|reminders|remind|yaad dila|yaad dilana|yaad dilao)\\b")
    private val PARTICLES = setOf(
        "ka", "ki", "ke", "ko", "hai", "hain", "hy", "tha", "thi", "the_", "kya", "kyaa", "aaya", "aaye", "aayi", "aya", "aye", "ayi", "aai", "hua", "hue",
        "mujhe", "mujhko", "mera", "mere", "meri", "humne", "koi", "kuch", "bhi", "zara", "jara", "na", "yaar", "wala", "wale", "wali", "karo", "kariye", "kijiye",
        "ne", "do", "dena", "de", "diya", "diye", "gaya", "gaye", "gayi", "aapke", "apne", "apna", "mein", "mai", "pe", "par", "hi_"
    )

    /** Hinglish greetings and thanks, turned into the English small talk the app already answers. */
    private val SMALL_TALK = linkedMapOf(
        Regex("(namaste|namaskar|pranam|ram ram|hello ji|hi ji|haan ji)( ji)?") to "hello",
        Regex("(kaise ho|kaisi ho|kese ho|kaise hain aap|kaise hai aap|kya haal hai|kya haal|kya hal hai|sab theek|sab badhiya)( yaar| bhai| ji)?") to "how are you",
        Regex("(shukriya|dhanyavad|dhanyawad|thanks yaar|thank you ji|thanks ji|bahut shukriya|thank you yaar)( ji| yaar)?") to "thank you"
    )

    fun looksHinglish(text: String): Boolean {
        val words = words(text)
        val hits = words.filter { it in MARKERS }
        return hits.any { it !in WEAK } || hits.size >= 2
    }

    fun toEnglish(original: String): Result {
        SMALL_TALK.entries.firstOrNull { it.key.matches(original.trim().lowercase(Locale.ROOT).replace(Regex("[!?.]+$"), "").trim()) }?.let { return Result(it.value, true) }
        if (!looksHinglish(original)) return Result(original, false)
        var s = " " + words(original).joinToString(" ") + " "
        fun sub(pattern: String, to: String) { s = Regex(pattern).replace(s, to) }

        // "yaad rakhna ..." (remember this) is not a data question: leave it as the user wrote it.
        if (Regex("\\byaad (?:rakhna|rakho|rakh lo|rakhlo|kar lo|karlo)\\b", RegexOption.IGNORE_CASE).containsMatchIn(original)) return Result(original, true)

        val reminderTalk = REMIND.containsMatchIn(s) || Regex("\\b(laga|lagao|lagado|set karo|set kar do)\\b").containsMatchIn(s)
        // Alarms and reminders have their own offline flow that reads the user's exact words.
        if (reminderTalk) return Result(original, true)
        val wantsShow = SHOW_VERBS.containsMatchIn(s)
        val wantsRead = READ_VERBS.containsMatchIn(s)
        s = SHOW_VERBS.replace(s, " ")
        s = READ_VERBS.replace(s, " read ")

        // Time words.
        sub(" (aaj|aj) (subah|savere) ", " this morning ")
        sub(" (aaj|aj) (shaam|sham|raat) ", " this evening ")
        sub(" (pichle|pichhle|last) (\\d+) (ghante|ghanta|ghanton) ", " last $2 hours ")
        sub(" (pichle|pichhle|last) (\\d+) (din|dino) ", " last $2 days ")
        sub(" (pichle|pichhle|last) (\\d+) (hafte|hafta) ", " last $2 weeks ")
        sub(" (pichle|pichhle) (ek )?ghante ", " last 1 hours ")
        sub(" (pichle|pichhle) (hafte|hafta) ", " last 7 days ")
        sub(" (is|iss) (hafte|hafta) ", " this week ")
        sub(" (pichle|pichhle) (mahine) ", " last 30 days ")
        sub(" (parso|parson) ", if (reminderTalk) " day after tomorrow " else " day before yesterday ")
        sub(" kal ", if (reminderTalk) " tomorrow " else " yesterday ")
        sub(" (aaj|aj) ", " today ")
        sub(" abhi ", " now ")
        // "7 baje subah" / "subah 7 baje" → "at 7 am".
        Regex(" (?:(subah|savere|dopahar|shaam|sham|raat) )?(\\d{1,2})(?:[:.](\\d{2}))? baje(?: (subah|savere|dopahar|shaam|sham|raat))? ").find(s)?.let { m ->
            val part = m.groupValues[1].ifBlank { m.groupValues[4] }
            val ampm = when (part) { "subah", "savere" -> " am"; "dopahar", "shaam", "sham", "raat" -> " pm"; else -> "" }
            val min = m.groupValues[3].takeIf { it.isNotBlank() }?.let { ":$it" } ?: ""
            s = s.replaceRange(m.range, " at ${m.groupValues[2]}$min$ampm ")
        }
        sub(" (\\d+) (minute|minut|min) (baad|mein|me) ", " in $1 minutes ")
        sub(" (\\d+) (ghante|ghanta) (baad|mein|me) ", " in $1 hours ")

        // Calls.
        sub(" (nahi|nahin|nai) (uthaya|uthayi|utha|uthaaya|receive kiya|receive kia) ", " missed ")
        sub(" (kaat|kaata|kata|kat) (diya|di|diye|dia)? ", " rejected ")
        if (Regex(" (maine|humne) ").containsMatchIn(s) && Regex(" (call|calls|phone) ").containsMatchIn(s)) {
            sub(" (call|calls|phone) (kiya|kiye|kia|kari|ki|tha|the)? ", " outgoing calls ")
        }
        sub(" (maine|humne) ", " ")
        sub(" (call|calls|phone) (kiya|kiye|kia|aaya|aaye|aayi|aya|aye|aai|kari|ki|tha|the) ", " calls ")
        sub(" phone ", " calls ")
        sub(" (missed|miss) (call|calls|kol) ", " missed calls ")

        // Questions.
        sub(" (kitne|kitna|kitni|kitno) ", " how many ")
        sub(" (kisne|kisko|kisse|kaun|kon|kiske|kiska|kiski) ", " who ")
        sub(" kab ", " when ")
        sub(" (sab|saare|sare|sabhi) ", " all ")
        sub(" (aur|or) ", " and ")
        sub(" naya | naye | nayi ", " new ")
        sub(" (sabse )?(latest|aakhri|akhri|last wala|last wale) ", " latest ")
        sub(" (pehla|pehle wala|sabse pehla) ", " first ")

        // "whatsapp ke messages" → notifications in whatsapp; other "messages" → sms.
        val hasType = Regex("\\b(calls?|sms|texts?|notifications?|notes?|memory|alarms?|reminders?)\\b").containsMatchIn(s)
        if (!hasType) {
            val app = CHAT_APPS.find(s)?.value
            s = if (app != null) Regex(" (messages?|msgs?|msg) ").replace(s, " notifications ").replace(" $app ", " from $app ").replace(Regex(" (from )?from $app "), " from $app ")
                else Regex(" (messages?|msgs?|msg) ").replace(s, " sms ")
        }

        // "papa ka sms", "papa se sms", "bank ke sms" → "sms from papa".
        val tokens = s.trim().split(' ').filter { it.isNotBlank() }.toMutableList()
        val out = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            val w = tokens[i]
            val next = tokens.getOrNull(i + 1)
            if ((next == "se" || next == "ka" || next == "ke" || next == "ki" || next == "wala" || next == "wale" || next == "wali") && isSenderWord(w)) {
                out += listOf("from", w); i += 2; continue
            }
            if (w !in PARTICLES && w != "se") out += w
            i++
        }
        var english = out.joinToString(" ").replace(Regex("\\bfrom (\\S+) from \\1\\b"), "from $1").replace(Regex("\\bin from (\\S+)"), "in $1").replace(Regex("\\s+"), " ").trim()
        // PocketMind reads the person/app after the data word: "from papa calls" → "calls from papa".
        english = Regex("\\bfrom (\\S+) ((?:unread |missed )?(?:calls?|sms|texts?|notifications?))\\b").replace(english, "$2 from $1")
        CHAT_APPS.find(english)?.let { m ->
            if (Regex("\\bnotifications?\\b").containsMatchIn(english) && !english.contains("from ${m.value}"))
                english = english.replace(Regex("\\b${Regex.escape(m.value)}\\b"), " ") + " from " + m.value
        }
        english = english.replace(Regex("\\s+"), " ").trim()
        // Bring an action word to the front so PocketMind's question rules see a data request.
        val question = QUESTION.containsMatchIn(original.lowercase(Locale.ROOT))
        val hasData = DATA_WORD.containsMatchIn(english)
        english = when {
            (wantsShow || wantsRead) && hasData -> "show " + english.replace(Regex("^read |\\bread\\b ?"), "").trim()
            question && hasData -> "check " + english.replace(Regex("^read |\\bread\\b ?"), "").trim()
            else -> english
        }.replace(Regex("\\s+"), " ").trim()
        if (english.isBlank()) return Result(original, true)
        return Result(english, true)
    }

    /** A word that can be the sender before "ka/se": not a time word, data word or Hindi particle. */
    private fun isSenderWord(w: String): Boolean =
        w !in PARTICLES && w !in setOf("today", "yesterday", "tomorrow", "now", "this", "morning", "evening", "week", "all", "who", "many", "how", "when", "latest", "first", "missed", "calls", "sms", "notifications", "notes", "and", "hours", "days", "last", "read", "at", "in") &&
            !w.all { it.isDigit() } && !DATA_WORD.matches(w)

    private fun words(text: String): List<String> = text.lowercase(Locale.ROOT).replace('’', '\'')
        .replace(Regex("[^\\p{L}\\p{N}:.\\s']"), " ").replace(Regex("(?<!\\d)[.:]|[.:](?!\\d)"), " ")
        .split(Regex("\\s+")).filter { it.isNotBlank() }
}
