package dev.skywalker.dash.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.skywalker.dash.Prefs

@Composable
fun SettingsScreen(
    prefs: Prefs,
    version: String,
    onSaved: () -> Unit,
    onCancel: () -> Unit,
    onChooseHomeApp: () -> Unit,
    onAppPermissions: () -> Unit,
    musicAccess: Boolean,
    onMusicAccess: () -> Unit,
) {
    var key by remember { mutableStateOf(prefs.geminiKey) }
    var showKey by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(prefs.geminiModel) }
    var place by remember { mutableStateOf(prefs.placeName) }
    var lat by remember { mutableStateOf(prefs.lat.toString()) }
    var lon by remember { mutableStateOf(prefs.lon.toString()) }
    var wake by remember { mutableStateOf(prefs.wakeWordEnabled) }
    var h24 by remember { mutableStateOf(prefs.use24h) }
    var dim by remember { mutableStateOf(prefs.nightDim) }
    var sunrise by remember { mutableStateOf(prefs.sunrise) }
    var photoBg by remember { mutableStateOf(prefs.photoBackground) }
    var alarmMin by remember { mutableStateOf(prefs.alarmMinutes) }

    BackHandler { onCancel() }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF0E1320))
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 40.dp, vertical = 24.dp),
    ) {
        Text("Flash settings", fontSize = 28.sp, color = Color.White)
        Text("Version $version", fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f))
        Spacer(Modifier.height(16.dp))

        Text("Voice assistant", fontSize = 18.sp, color = Color(0xFFFFC857))
        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            label = { Text("Gemini API key (from aistudio.google.com)") },
            singleLine = true,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = showKey, onCheckedChange = { showKey = it })
            Spacer(Modifier.width(8.dp))
            Text("Show key", color = Color.White)
        }
        OutlinedTextField(
            value = model,
            onValueChange = { model = it },
            label = { Text("Gemini model") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        SwitchRow("Wake word “Hey Flash” (otherwise tap the clock to talk)", wake) { wake = it }

        Spacer(Modifier.height(12.dp))
        Text("Location (for weather)", fontSize = 18.sp, color = Color(0xFFFFC857))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(place, { place = it }, label = { Text("Place name") }, singleLine = true, modifier = Modifier.weight(1.4f))
            OutlinedTextField(
                lat, { lat = it }, label = { Text("Latitude") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                lon, { lon = it }, label = { Text("Longitude") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(12.dp))
        Text("Display", fontSize = 18.sp, color = Color(0xFFFFC857))
        SwitchRow("24-hour clock", h24) { h24 = it }
        SwitchRow("Dim the screen at night (11 PM – 6 AM)", dim) { dim = it }
        SwitchRow("Photo background (photos from an album named “Flash”, or your recent photos)", photoBg) { photoBg = it }

        Spacer(Modifier.height(12.dp))
        Text("Alarm", fontSize = 18.sp, color = Color(0xFFFFC857))
        Text(
            if (alarmMin >= 0) "Alarm set for %d:%02d %s. Say “Hey Flash, cancel the alarm” or tap below.".format(
                if (alarmMin / 60 % 12 == 0) 12 else alarmMin / 60 % 12, alarmMin % 60, if (alarmMin >= 720) "PM" else "AM",
            ) else "No alarm. Say “Hey Flash, set an alarm for 6:30 AM”. Timers: “Hey Flash, set a 10 minute timer”.",
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 14.sp,
        )
        if (alarmMin >= 0) OutlinedButton(onClick = { alarmMin = -1 }) { Text("Clear alarm") }
        SwitchRow("Sunrise wake-up: brighten the screen 15 minutes before the alarm", sunrise) { sunrise = it }

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = {
                prefs.geminiKey = key
                prefs.geminiModel = model
                prefs.placeName = place
                lat.toDoubleOrNull()?.let { prefs.lat = it }
                lon.toDoubleOrNull()?.let { prefs.lon = it }
                prefs.wakeWordEnabled = wake
                prefs.use24h = h24
                prefs.nightDim = dim
                prefs.sunrise = sunrise
                prefs.photoBackground = photoBg
                if (alarmMin < 0) prefs.alarmMinutes = -1
                onSaved()
            }) { Text("Save") }
            OutlinedButton(onClick = onCancel) { Text("Cancel") }
        }
        Spacer(Modifier.height(16.dp))
        Text("Phone setup", fontSize = 18.sp, color = Color(0xFFFFC857))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onChooseHomeApp) { Text("Choose Home app") }
            OutlinedButton(onClick = onAppPermissions) { Text("App permissions") }
            OutlinedButton(onClick = onMusicAccess) { Text(if (musicAccess) "Music display: on ✓" else "Show music playing") }
        }
        if (!musicAccess) Text(
            "To show music: tap 'Show music playing' and turn on Flash. If Android says it's a restricted setting, " +
                "go to App permissions → ⋮ (top right) → Allow restricted settings, then try again.",
            fontSize = 13.sp,
            color = Color.White.copy(alpha = 0.6f),
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            "Set Flash as the Home app so it opens automatically after a restart. " +
                "To leave Flash, choose your normal launcher here again.",
            fontSize = 13.sp,
            color = Color.White.copy(alpha = 0.6f),
            modifier = Modifier.padding(top = 6.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text("Recent problems", fontSize = 18.sp, color = Color(0xFFFFC857))
        if (dev.skywalker.dash.DebugLog.lines.isEmpty()) {
            Text("None so far 👍", color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp)
        } else {
            for (line in dev.skywalker.dash.DebugLog.lines) {
                Text(line, color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = checked, onCheckedChange = onChange)
        Spacer(Modifier.width(12.dp))
        Text(label, color = Color.White, fontSize = 16.sp)
    }
}
