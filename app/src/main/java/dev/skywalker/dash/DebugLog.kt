package dev.skywalker.dash

import androidx.compose.runtime.mutableStateListOf
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Last few problems, shown in Settings so they're easy to screenshot. */
object DebugLog {
    val lines = mutableStateListOf<String>()
    private val fmt = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun add(msg: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            lines.add(0, "${LocalTime.now().format(fmt)}  $msg")
            while (lines.size > 25) lines.removeAt(lines.size - 1)
        }
    }
}
