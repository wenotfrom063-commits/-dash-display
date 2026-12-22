package dev.skywalker.dash

import java.time.LocalTime

/**
 * Handles timer/alarm requests locally (no Gemini needed).
 * Returns the spoken reply, or null if the request isn't a timer/alarm command.
 */
class Commands(private val alarms: Alarms) {

    private val numberWords = mapOf(
        "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11,
        "twelve" to 12, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty" to 40,
        "forty-five" to 45, "fifty" to 50, "sixty" to 60, "ninety" to 90,
    )

    fun handle(raw: String): String? {
        val t = raw.lowercase().replace("’", "'")
        val cancel = Regex("\\b(cancel|stop|delete|remove|turn off|clear)\\b").containsMatchIn(t)

        if (alarms.ringing != null && (cancel || t.contains("dismiss") || t.contains("snooze") || t.contains("okay"))) {
            alarms.stopRinging()
            return "Okay."
        }

        if (t.contains("timer")) {
            if (cancel) {
                return if (alarms.timerEnd != 0L) { alarms.cancelTimer(); "Timer cancelled." } else "There's no timer running."
            }
            if (Regex("(how (much|long)|time left|remaining)").containsMatchIn(t)) {
                val s = alarms.timerRemainingSec()
                return if (s == 0L) "There's no timer running." else "${spokenDuration(s)} left."
            }
            val secs = parseDuration(t) ?: return "How long should the timer be?"
            alarms.startTimer(secs)
            return "Timer set for ${spokenDuration(secs)}."
        }

        if (t.contains("alarm") || t.contains("wake me")) {
            if (cancel) {
                return if (alarms.alarmMin >= 0) { alarms.cancelAlarm(); "Alarm cancelled." } else "There's no alarm set."
            }
            if (Regex("(what time|when is|is there)").containsMatchIn(t)) {
                return if (alarms.alarmMin >= 0) "Your alarm is set for ${alarms.alarmLabel()}." else "There's no alarm set."
            }
            val min = parseClock(t) ?: return "What time should I set the alarm for?"
            alarms.setAlarm(min)
            return "Alarm set for ${alarms.alarmLabel()}. I'll slowly brighten the screen ${Alarms.SUNRISE_MINUTES} minutes before."
        }
        return null
    }

    private fun num(token: String): Int? = token.toIntOrNull() ?: numberWords[token]

    /** "10 minutes", "an hour and a half", "1 hour 20 min", "30 seconds", "half an hour". */
    fun parseDuration(t: String): Long? {
        var total = 0L
        if (Regex("half an hour").containsMatchIn(t)) total += 30 * 60
        val re = Regex("(\\d+|[a-z-]+)\\s*(hours?|hrs?|minutes?|mins?|seconds?|secs?)\\b")
        for (m in re.findAll(t)) {
            val n = num(m.groupValues[1]) ?: continue
            val unit = m.groupValues[2]
            total += when {
                unit.startsWith("h") -> n * 3600L
                unit.startsWith("m") -> n * 60L
                else -> n.toLong()
            }
        }
        if (Regex("(hours?|minutes?) and a half").containsMatchIn(t)) {
            total += if (Regex("hours? and a half").containsMatchIn(t)) 1800 else 30
        }
        return total.takeIf { it > 0 }
    }

    /** "6:30 am", "7 a.m.", "6 30 pm", "at 7" (picks the next upcoming one). Returns minutes after midnight. */
    fun parseClock(t: String): Int? {
        val cleaned = t.replace("a.m.", "am").replace("p.m.", "pm").replace("a.m", "am").replace("p.m", "pm")
        val m = Regex("(\\d{1,2})(?:[:. ](\\d{2}))?\\s*(am|pm)?").findAll(cleaned)
            .firstOrNull { it.groupValues[1].toInt() in 0..23 } ?: return null
        var h = m.groupValues[1].toInt()
        val mm = m.groupValues[2].toIntOrNull() ?: 0
        if (mm > 59) return null
        var ampm = m.groupValues[3]
        if (ampm.isEmpty()) {
            if (cleaned.contains("morning")) ampm = "am"
            if (cleaned.contains("evening") || cleaned.contains("night") || cleaned.contains("afternoon")) ampm = "pm"
        }
        when (ampm) {
            "am" -> if (h == 12) h = 0
            "pm" -> if (h < 12) h += 12
            else -> if (h in 1..12) {
                // No am/pm said: choose whichever of h or h+12 comes next.
                val now = LocalTime.now()
                val a = h % 12 * 60 + mm
                val b = a + 12 * 60
                val nowMin = now.hour * 60 + now.minute
                fun until(x: Int) = (x - nowMin + 1440) % 1440
                return if (until(a) <= until(b)) a else b
            }
        }
        return h * 60 + mm
    }

    private fun spokenDuration(s: Long): String {
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        val parts = mutableListOf<String>()
        if (h > 0) parts += "$h hour" + if (h > 1) "s" else ""
        if (m > 0) parts += "$m minute" + if (m > 1) "s" else ""
        if (sec > 0 && h == 0L) parts += "$sec second" + if (sec > 1) "s" else ""
        return parts.joinToString(" and ").ifEmpty { "0 seconds" }
    }
}
