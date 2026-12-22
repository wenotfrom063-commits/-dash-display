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
                    )
                } else {
                    DashScreen(
                        prefs = prefs,
                        assistant = assistant,
                        night = night,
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
            while (true) {
                updateNight()
                delay(60_000L)
            }
        }
    }

    private fun updateNight() {
        val h = LocalTime.now().hour
        night = prefs.nightDim && (h >= 23 || h < 6)
        window.attributes = window.attributes.apply {
            screenBrightness = if (night) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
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
    }

    override fun onPause() {
        assistant.stop()
        super.onPause()
    }

    override fun onDestroy() {
        assistant.destroy()
        super.onDestroy()
    }
}
