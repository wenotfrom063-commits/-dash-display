package dev.skywalker.dash

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("dash", Context.MODE_PRIVATE)

    private fun str(key: String, def: String) = sp.getString(key, def) ?: def
    private fun put(key: String, v: String) = sp.edit().putString(key, v).apply()
    private fun bool(key: String, def: Boolean) = sp.getBoolean(key, def)
    private fun putBool(key: String, v: Boolean) = sp.edit().putBoolean(key, v).apply()

    var geminiKey: String
        get() = str("geminiKey", "")
        set(v) = put("geminiKey", v.trim())

    var geminiModel: String
        get() = str("geminiModel", "gemini-flash-latest")
        set(v) = put("geminiModel", v.trim().ifEmpty { "gemini-flash-latest" })

    var placeName: String
        get() = str("placeName", "Surathkal")
        set(v) = put("placeName", v.trim().ifEmpty { "Surathkal" })

    var lat: Double
        get() = str("lat", "13.0107").toDoubleOrNull() ?: 13.0107
        set(v) = put("lat", v.toString())

    var lon: Double
        get() = str("lon", "74.7946").toDoubleOrNull() ?: 74.7946
        set(v) = put("lon", v.toString())

    var wakeWordEnabled: Boolean
        get() = bool("wake", true)
        set(v) = putBool("wake", v)

    var use24h: Boolean
        get() = bool("24h", false)
        set(v) = putBool("24h", v)

    var nightDim: Boolean
        get() = bool("nightDim", true)
        set(v) = putBool("nightDim", v)

    /** Alarm as minutes after midnight, -1 = none. */
    var alarmMinutes: Int
        get() = sp.getInt("alarmMin", -1)
        set(v) = sp.edit().putInt("alarmMin", v).apply()

    var sunrise: Boolean
        get() = bool("sunrise", true)
        set(v) = putBool("sunrise", v)

    var photoBackground: Boolean
        get() = bool("photoBg", false)
        set(v) = putBool("photoBg", v)
}
