package dev.skywalker.dash

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

enum class Sky { CLEAR, PARTLY, CLOUDY, FOG, RAIN, STORM }

data class HourItem(val label: String, val temp: Int, val code: Int, val isDay: Boolean, val rainPct: Int)
data class DayItem(val label: String, val code: Int, val max: Int, val min: Int, val rainPct: Int)
data class Weather(
    val temp: Int,
    val feels: Int,
    val humidity: Int,
    val wind: Int,
    val code: Int,
    val isDay: Boolean,
    val hours: List<HourItem>,
    val days: List<DayItem>,
)

fun skyFor(code: Int): Sky = when (code) {
    0 -> Sky.CLEAR
    1, 2 -> Sky.PARTLY
    3 -> Sky.CLOUDY
    45, 48 -> Sky.FOG
    in 51..67, in 80..82 -> Sky.RAIN
    in 95..99 -> Sky.STORM
    else -> Sky.CLOUDY
}

fun describe(code: Int): String = when (code) {
    0 -> "Clear"
    1 -> "Mostly clear"
    2 -> "Partly cloudy"
    3 -> "Overcast"
    45, 48 -> "Foggy"
    in 51..57 -> "Drizzle"
    in 61..65 -> "Rain"
    66, 67 -> "Freezing rain"
    in 71..77 -> "Snow"
    in 80..82 -> "Showers"
    85, 86 -> "Snow showers"
    95 -> "Thunderstorm"
    96, 99 -> "Thunderstorm, hail"
    else -> "—"
}

fun emoji(code: Int, isDay: Boolean): String = when (skyFor(code)) {
    Sky.CLEAR -> if (isDay) "☀️" else "🌙"
    Sky.PARTLY -> if (isDay) "⛅" else "☁️"
    Sky.CLOUDY -> "☁️"
    Sky.FOG -> "🌫️"
    Sky.RAIN -> "🌧️"
    Sky.STORM -> "⛈️"
}

object WeatherRepo {
    private val client = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()

    suspend fun fetch(lat: Double, lon: Double): Weather = withContext(Dispatchers.IO) {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day,weather_code,wind_speed_10m" +
            "&hourly=temperature_2m,weather_code,precipitation_probability,is_day" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&timezone=auto&forecast_days=6"
        client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Weather HTTP ${resp.code}")
            parse(JSONObject(resp.body?.string().orEmpty()))
        }
    }

    private fun parse(j: JSONObject): Weather {
        val cur = j.getJSONObject("current")
        val curTime = cur.getString("time") // e.g. 2026-12-22T18:15

        val h = j.getJSONObject("hourly")
        val hTimes = h.getJSONArray("time")
        val hTemp = h.getJSONArray("temperature_2m")
        val hCode = h.getJSONArray("weather_code")
        val hRain = h.getJSONArray("precipitation_probability")
        val hDay = h.getJSONArray("is_day")
        val hourPrefix = curTime.take(13)
        var start = 0
        for (i in 0 until hTimes.length()) {
            if (hTimes.getString(i) >= hourPrefix) { start = i; break }
        }
        val hourFmt = DateTimeFormatter.ofPattern("h a", Locale.ENGLISH)
        val hours = (start + 1 until minOf(start + 7, hTimes.length())).map { i ->
            HourItem(
                label = LocalDateTime.parse(hTimes.getString(i)).format(hourFmt),
                temp = hTemp.getDouble(i).roundToInt(),
                code = hCode.getInt(i),
                isDay = hDay.optInt(i, 1) == 1,
                rainPct = hRain.optInt(i, 0),
            )
        }

        val d = j.getJSONObject("daily")
        val dTimes = d.getJSONArray("time")
        val today = LocalDate.now()
        val days = (0 until dTimes.length()).map { i ->
            val date = LocalDate.parse(dTimes.getString(i))
            DayItem(
                label = if (date == today) "Today" else date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
                code = d.getJSONArray("weather_code").getInt(i),
                max = d.getJSONArray("temperature_2m_max").getDouble(i).roundToInt(),
                min = d.getJSONArray("temperature_2m_min").getDouble(i).roundToInt(),
                rainPct = d.getJSONArray("precipitation_probability_max").optInt(i, 0),
            )
        }

        return Weather(
            temp = cur.getDouble("temperature_2m").roundToInt(),
            feels = cur.getDouble("apparent_temperature").roundToInt(),
            humidity = cur.getInt("relative_humidity_2m"),
            wind = cur.getDouble("wind_speed_10m").roundToInt(),
            code = cur.getInt("weather_code"),
            isDay = cur.optInt("is_day", 1) == 1,
            hours = hours,
            days = days,
        )
    }
}
