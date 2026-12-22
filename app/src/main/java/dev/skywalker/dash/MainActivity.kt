package dev.skywalker.dash

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import dev.skywalker.dash.ui.DashScreen
import dev.skywalker.dash.ui.SettingsScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalTime

class MainActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private lateinit var assistant: Assistant
    private lateinit var music: NowPlayingWatcher
    private lateinit var alarms: Alarms
    private var sunrise by mutableStateOf<Float?>(null)

    private val photoPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refreshKey++ }

    private var refreshKey by mutableIntStateOf(0)
    private var night by mutableStateOf(false)
    private var showSettings by mutableStateOf(false)

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshKey++
            assistant.start()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        assistant = Assistant(this, prefs, lifecycleScope)
        assistant.init()
        music = NowPlayingWatcher(this)
        assistant.onVoiceStart = { music.pauseForVoice() }
        assistant.onVoiceEnd = { music.resumeAfterVoice() }
        alarms = Alarms(this, prefs)
        val commands = Commands(alarms)
        assistant.commandHandler = { commands.handle(it) }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()

        // Dash acts as a Home app: Back does nothing on the main screen.
        onBackPressedDispatcher.addCallback(this) { }

        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (_: Exception) { "?" }

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                if (showSettings) {
                    SettingsScreen(
                        prefs = prefs,
                        version = version,
                        onSaved = {
                            showSettings = false
                            alarms.reload()
                            if (prefs.photoBackground && !PhotoRepo.hasPermission(this)) {
                                photoPermissionLauncher.launch(PhotoRepo.permissions())
                            }
                            refreshKey++
                            updateNight()
                            hideSystemBars()
                            assistant.restart()
                        },
                        onCancel = {
                            showSettings = false
                            hideSystemBars()
                        },
                        onChooseHomeApp = { open(Intent(Settings.ACTION_HOME_SETTINGS)) },
                        onAppPermissions = {
                            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                        },
                        musicAccess = music.hasAccess,
                        onMusicAccess = { open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                    )
                } else {
                    DashScreen(
                        prefs = prefs,
                        assistant = assistant,
                        music = music,
                        alarms = alarms,
                        night = night,
                        sunrise = sunrise,
                        refreshKey = refreshKey,
                        onOpenSettings = { showSettings = true },
                    )
                }
            }
        }

        val needed = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CALENDAR)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray())

        lifecycleScope.launch {
            var n = 0
            while (true) {
                alarms.tick(java.time.LocalDateTime.now())
                if (n++ % 5 == 0) updateNight()
                delay(1_000L)
            }
        }
    }

    private var lastBrightness = -2f

    private fun updateNight() {
        val h = LocalTime.now().hour
        night = prefs.nightDim && (h >= 23 || h < 6)
        sunrise = alarms.sunriseProgress()
        val s = sunrise
        val brightness = when {
            alarms.ringing != null -> 1f
            s != null -> 0.02f + 0.98f * s * s
            night -> 0.02f
            else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        if (brightness != lastBrightness) {
            lastBrightness = brightness
            window.attributes = window.attributes.apply { screenBrightness = brightness }
        }
    }

    private fun open(intent: Intent) {
        try { startActivity(intent) } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Exception) {}
        }
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        updateNight()
        assistant.start()
        music.start()
    }

    override fun onPause() {
        assistant.stop()
        music.stop()
        super.onPause()
    }

    override fun onDestroy() {
        alarms.release()
        assistant.destroy()
        super.onDestroy()
    }
}
