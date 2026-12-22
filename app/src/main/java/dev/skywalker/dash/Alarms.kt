package dev.skywalker.dash

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Voice timers, a one-shot alarm, and the sunrise wake-up before it. */
class Alarms(private val ctx: Context, private val prefs: Prefs) {
    companion object {
        const val SUNRISE_MINUTES = 15
        private const val RING_LIMIT_MS = 2 * 60_000L
    }

    /** Epoch millis when the timer ends, 0 = no timer. */
    var timerEnd by mutableLongStateOf(0L)
        private set
    var timerTotalSec by mutableLongStateOf(0L)
        private set

    /** Alarm time as minutes after midnight, -1 = none. */
    var alarmMin by mutableIntStateOf(prefs.alarmMinutes)
        private set

    /** Non-null while something is ringing; the text to show. */
    var ringing by mutableStateOf<String?>(null)
        private set

    private var ringtone: Ringtone? = null
    private var ringStarted = 0L
    private var lastAlarmDate: LocalDate? = null

    // ---------- Timer ----------

    fun startTimer(seconds: Long) {
        timerTotalSec = seconds
        timerEnd = System.currentTimeMillis() + seconds * 1000
    }

    fun cancelTimer() { timerEnd = 0L }

    fun timerRemainingSec(): Long =
        if (timerEnd == 0L) 0 else maxOf(0L, (timerEnd - System.currentTimeMillis() + 999) / 1000)

    // ---------- Alarm ----------

    fun setAlarm(minutes: Int) {
        alarmMin = minutes
        prefs.alarmMinutes = minutes
        lastAlarmDate = null
    }

    fun cancelAlarm() = setAlarm(-1)

    /** Re-read the alarm after Settings changed it. */
    fun reload() { alarmMin = prefs.alarmMinutes }

    fun alarmLabel(): String =
        if (alarmMin < 0) "" else LocalTime.of(alarmMin / 60, alarmMin % 60)
            .format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))

    /** 0..1 while within the sunrise window before the alarm, else null. */
    fun sunriseProgress(now: LocalDateTime = LocalDateTime.now()): Float? {
        if (alarmMin < 0 || !prefs.sunrise) return null
        val nowMin = now.hour * 60 + now.minute + now.second / 60f
        var diff = alarmMin - nowMin
        if (diff < 0) diff += 24 * 60
        if (diff > SUNRISE_MINUTES) return null
        return (1f - diff / SUNRISE_MINUTES).coerceIn(0f, 1f)
    }

    /** Call every second. */
    fun tick(now: LocalDateTime) {
        if (timerEnd != 0L && System.currentTimeMillis() >= timerEnd) {
            timerEnd = 0L
            ring("⏱  Timer done")
        }
        if (alarmMin >= 0 && now.hour * 60 + now.minute == alarmMin && lastAlarmDate != now.toLocalDate()) {
            lastAlarmDate = now.toLocalDate()
            val label = alarmLabel()
            cancelAlarm() // one-shot
            ring("⏰  Good morning! It's $label")
        }
        if (ringing != null && System.currentTimeMillis() - ringStarted > RING_LIMIT_MS) stopRinging()
    }

    private fun ring(message: String) {
        ringing = message
        ringStarted = System.currentTimeMillis()
        try {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ringtone?.stop()
            ringtone = RingtoneManager.getRingtone(ctx, uri)?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                if (Build.VERSION.SDK_INT >= 28) isLooping = true
                play()
            }
        } catch (_: Exception) {}
    }

    fun stopRinging() {
        try { ringtone?.stop() } catch (_: Exception) {}
        ringtone = null
        ringing = null
    }

    fun release() = stopRinging()
}
