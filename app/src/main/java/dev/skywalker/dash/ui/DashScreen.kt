package dev.skywalker.dash.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.skywalker.dash.AState
import dev.skywalker.dash.Alarms
import dev.skywalker.dash.PhotoRepo
import dev.skywalker.dash.Assistant
import dev.skywalker.dash.CalEvent
import dev.skywalker.dash.CalendarRepo
import dev.skywalker.dash.NowPlayingWatcher
import dev.skywalker.dash.Track
import dev.skywalker.dash.Prefs
import dev.skywalker.dash.Sky
import dev.skywalker.dash.Weather
import dev.skywalker.dash.WeatherRepo
import dev.skywalker.dash.describe
import dev.skywalker.dash.emoji
import dev.skywalker.dash.skyFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Accent = Color(0xFFFFC857)
private val shadowStyle = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 2f), 10f))

@Composable
private fun T(
    text: String,
    size: TextUnit,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Color.White,
    style: FontStyle = FontStyle.Normal,
    maxLines: Int = 1,
) = Text(
    text = text,
    modifier = modifier,
    fontSize = size,
    lineHeight = size * 1.1f,
    fontWeight = weight,
    fontStyle = style,
    color = color,
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
    style = shadowStyle,
)

@Composable
fun DashScreen(
    prefs: Prefs,
    assistant: Assistant,
    music: NowPlayingWatcher,
    alarms: Alarms,
    night: Boolean,
    sunrise: Float?,
    refreshKey: Int,
    onOpenSettings: () -> Unit,
) {
    val ctx = LocalContext.current
    var weather by remember { mutableStateOf<Weather?>(null) }
    var weatherError by remember { mutableStateOf<String?>(null) }
    var events by remember { mutableStateOf<List<CalEvent>>(emptyList()) }

    LaunchedEffect(refreshKey) {
        while (true) {
            try {
                val w = WeatherRepo.fetch(prefs.lat, prefs.lon)
                weather = w
                weatherError = null
                val today = w.days.firstOrNull()
                assistant.weatherContext = "Current weather in ${prefs.placeName}: ${w.temp}°C, ${describe(w.code).lowercase()}, " +
                    "humidity ${w.humidity}%." + (today?.let { " Today: high ${it.max}°C, low ${it.min}°C, rain chance ${it.rainPct}%." } ?: "")
            } catch (e: Exception) {
                weatherError = e.message
            }
            delay(if (weather == null) 60_000L else 15 * 60_000L)
        }
    }
    LaunchedEffect(refreshKey) {
        while (true) {
            events = withContext(Dispatchers.IO) { CalendarRepo.upcoming(ctx) }
            delay(5 * 60_000L)
        }
    }
    val now by produceState(LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            alarms.tick(value)
            delay(1000L - System.currentTimeMillis() % 1000L)
        }
    }

    val w = weather
    val sky = w?.let { skyFor(it.code) } ?: Sky.CLEAR
    val isDay = w?.isDay ?: (LocalTime.now().hour in 6..17)
    // Tiny shift every minute to protect the screen from burn-in.
    val shifts = listOf(0 to 0, 3 to 2, 0 to 4, -3 to 2)
    val (sx, sy) = shifts[now.minute % shifts.size]

    Box(Modifier.fillMaxSize()) {
        if (prefs.photoBackground && PhotoRepo.hasPermission(ctx)) {
            PhotoBackground(refreshKey, fallback = { WeatherBackground(sky, isDay, Modifier.fillMaxSize()) })
        } else {
            WeatherBackground(sky, isDay, Modifier.fillMaxSize())
        }

        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 32.dp, vertical = 20.dp)
                .offset(sx.dp, sy.dp),
        ) {
            // ---------- Left: clock + weather ----------
            BoxWithConstraints(
                Modifier
                    .weight(1.45f)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { assistant.askByTap() },
            ) {
                val clockSize = minOf(maxWidth.value * 0.29f, maxHeight.value * 0.44f).sp
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        T(
                            now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)),
                            24.sp, color = Color.White.copy(alpha = 0.9f),
                        )
                        Row(verticalAlignment = Alignment.Bottom) {
                            val pattern = if (prefs.use24h) "HH:mm" else "h:mm"
                            T(now.format(DateTimeFormatter.ofPattern(pattern)), clockSize, weight = FontWeight.Light)
                            if (!prefs.use24h) {
                                T(
                                    now.format(DateTimeFormatter.ofPattern("a", Locale.ENGLISH)),
                                    clockSize * 0.22f,
                                    modifier = Modifier.padding(start = 8.dp, bottom = 22.dp),
                                    color = Color.White.copy(alpha = 0.85f),
                                )
                            }
                        }
                    }
                    if (w != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            T(emoji(w.code, w.isDay), 46.sp)
                            Spacer(Modifier.width(14.dp))
                            Column {
                                T("${w.temp}°  ${describe(w.code)}", 32.sp, weight = FontWeight.Medium)
                                T(
                                    "Feels ${w.feels}° · Humidity ${w.humidity}% · Wind ${w.wind} km/h · ${prefs.placeName}",
                                    15.sp, color = Color.White.copy(alpha = 0.85f),
                                )
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            for (hItem in w.hours) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    T(hItem.label, 14.sp, color = Color.White.copy(alpha = 0.8f))
                                    T(emoji(hItem.code, hItem.isDay), 22.sp)
                                    T("${hItem.temp}°", 18.sp, weight = FontWeight.Medium)
                                    if (hItem.rainPct >= 20) T("${hItem.rainPct}%", 12.sp, color = Color(0xFF9FD3FF))
                                }
                            }
                        }
                    } else {
                        T(if (weatherError != null) "Weather unavailable — retrying" else "Loading weather…", 20.sp)
                    }
                }
            }

            Spacer(Modifier.width(24.dp))

            // ---------- Right: calendar + days ----------
            Column(Modifier.weight(1f).fillMaxHeight()) {
                CalendarCard(events, CalendarRepo.hasPermission(ctx), Modifier.weight(1f).fillMaxWidth())
                music.track?.let { tr ->
                    Spacer(Modifier.height(10.dp))
                    NowPlayingCard(tr, music)
                }
                Spacer(Modifier.height(12.dp))
                if (w != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        for (d in w.days.take(5)) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                T(d.label, 14.sp, color = Color.White.copy(alpha = 0.85f))
                                T(emoji(d.code, true), 20.sp)
                                T("${d.max}° ${d.min}°", 14.sp)
                            }
                        }
                    }
                }
            }
        }

        // Status + settings, top right
        Row(
            Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val statusText = when (assistant.state) {
                AState.WAITING_WAKE -> "🎙 Say “Hey Dash”"
                AState.IDLE -> if (prefs.wakeWordEnabled) "" else "Tap the clock to talk"
                AState.LOADING -> assistant.status
                AState.OFF, AState.ERROR -> assistant.status
                else -> ""
            }
            if (alarms.alarmMin >= 0) {
                T("⏰ ${alarms.alarmLabel()}", 14.sp, color = Color.White.copy(alpha = 0.85f))
                Spacer(Modifier.width(12.dp))
            }
            if (statusText.isNotBlank()) T(statusText, 13.sp, color = Color.White.copy(alpha = 0.75f))
            Spacer(Modifier.width(10.dp))
            T(
                "⚙",
                22.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { onOpenSettings() }
                    .padding(6.dp),
                color = Color.White.copy(alpha = 0.7f),
            )
        }

        // Assistant bubble
        val showBubble = assistant.state == AState.LISTENING || assistant.state == AState.THINKING ||
            assistant.state == AState.SPEAKING || assistant.answer.isNotBlank()
        AnimatedVisibility(
            visible = showBubble,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
        ) {
            AssistantBubble(assistant)
        }

        // Timer countdown, top centre
        if (alarms.timerEnd != 0L) {
            val left = alarms.timerRemainingSec()
            val text = if (left >= 3600) "%d:%02d:%02d".format(left / 3600, left % 3600 / 60, left % 60)
            else "%d:%02d".format(left / 60, left % 60)
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.5f))
                    .border(1.5.dp, Accent, RoundedCornerShape(50))
                    .clickable { alarms.cancelTimer() }
                    .padding(horizontal = 18.dp, vertical = 4.dp),
            ) { T("⏱ $text", 28.sp, weight = FontWeight.Medium) }
        }

        if (night && sunrise == null) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
        if (sunrise != null) {
            // Warm sunrise glow that fades in before the alarm
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(Color(0xFFFFB347).copy(alpha = 0.10f + 0.25f * sunrise), Color(0xFFFF6F3C).copy(alpha = 0.20f * sunrise)),
                    ),
                ),
            )
        }

        // Ringing: full screen, tap anywhere to stop
        alarms.ringing?.let { msg ->
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xEE1A1208))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { alarms.stopRinging() },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    T(msg, 44.sp, weight = FontWeight.SemiBold)
                    Spacer(Modifier.height(16.dp))
                    T("Tap anywhere to stop", 20.sp, color = Accent)
                }
            }
        }
    }
}

@Composable
private fun PhotoBackground(refreshKey: Int, fallback: @Composable () -> Unit) {
    val ctx = LocalContext.current
    var photos by remember { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    var current by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(refreshKey) {
        while (true) {
            photos = withContext(Dispatchers.IO) { PhotoRepo.list(ctx) }
            delay(30 * 60_000L)
        }
    }
    LaunchedEffect(photos) {
        var i = 0
        while (photos.isNotEmpty()) {
            val uri = photos[i % photos.size]
            val bmp = withContext(Dispatchers.IO) { PhotoRepo.load(ctx, uri) }
            if (bmp != null) current = bmp.asImageBitmap()
            i++
            delay(30_000L)
        }
    }
    val img = current
    if (img == null) {
        fallback()
        return
    }
    Box(Modifier.fillMaxSize()) {
        Crossfade(targetState = img, animationSpec = tween(1500), label = "photo") { b ->
            Image(
                bitmap = b,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        // Darken so the clock stays readable
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.25f), Color.Black.copy(alpha = 0.45f))),
            ),
        )
    }
}

@Composable
private fun CalendarCard(events: List<CalEvent>, hasPermission: Boolean, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(Color.Black.copy(alpha = 0.42f))
            .border(2.dp, Accent.copy(alpha = 0.85f), RoundedCornerShape(22.dp))
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        T("📅  UP NEXT", 17.sp, weight = FontWeight.Bold, color = Accent)
        Spacer(Modifier.height(10.dp))
        when {
            !hasPermission -> T("Allow calendar access in Settings to see events", 17.sp, maxLines = 3)
            events.isEmpty() -> T("Nothing in the next 7 days 🎉", 19.sp, maxLines = 2)
            else -> events.forEachIndexed { i, e ->
                val first = i == 0
                Row(Modifier.padding(vertical = if (first) 4.dp else 5.dp)) {
                    Box(
                        Modifier
                            .width(5.dp)
                            .height(if (first) 50.dp else 38.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(e.color).copy(alpha = 1f)),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        T(e.title, if (first) 24.sp else 19.sp, weight = if (first) FontWeight.SemiBold else FontWeight.Medium)
                        T(
                            CalendarRepo.whenLabel(e),
                            if (first) 16.sp else 14.sp,
                            color = if (CalendarRepo.isToday(e)) Accent else Color.White.copy(alpha = 0.75f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantBubble(a: Assistant) {
    val icon = when (a.state) {
        AState.LISTENING -> "🎙"
        AState.THINKING -> "💭"
        AState.SPEAKING -> "🔊"
        else -> "💬"
    }
    Row(
        Modifier
            .widthIn(max = 620.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xE6101522))
            .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(24.dp))
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(icon, 28.sp)
        Spacer(Modifier.width(14.dp))
        Column {
            val heardText = when {
                a.heard.isNotBlank() -> "“${a.heard}”"
                a.state == AState.LISTENING -> "Listening…"
                else -> ""
            }
            if (heardText.isNotBlank()) T(heardText, 16.sp, style = FontStyle.Italic, color = Color.White.copy(alpha = 0.8f), maxLines = 2)
            if (a.state == AState.THINKING) T("Thinking…", 20.sp)
            if (a.answer.isNotBlank()) T(a.answer, 20.sp, maxLines = 4)
        }
    }
}

@Composable
private fun NowPlayingCard(tr: Track, music: NowPlayingWatcher) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.Black.copy(alpha = 0.42f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (tr.art != null) {
            Image(
                bitmap = tr.art.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)),
            )
        } else {
            Box(
                Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) { T("🎵", 24.sp) }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            T(tr.title, 17.sp, weight = FontWeight.SemiBold)
            val sub = listOf(tr.artist, tr.app).filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotBlank()) T(sub, 13.sp, color = Color.White.copy(alpha = 0.75f))
        }
        MusicButton("⏮") { music.previous() }
        MusicButton(if (tr.playing) "⏸" else "▶") { music.playPause() }
        MusicButton("⏭") { music.next() }
    }
}

@Composable
private fun MusicButton(symbol: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(50)).clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) { T(symbol, 22.sp) }
}
