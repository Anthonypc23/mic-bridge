package io.github.anthonypc23.micbridge

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import io.github.anthonypc23.micbridge.ui.MainScreen
import io.github.anthonypc23.micbridge.ui.MicBridgeTheme

class MainActivity : ComponentActivity() {

    private lateinit var prefs: Prefs
    private var batteryOk by mutableStateOf(true)
    private var micDenied by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val mic = result[Manifest.permission.RECORD_AUDIO] ?: hasMicPermission()
        micDenied = !mic
        if (mic) MicService.start(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        prefs = Prefs(this)
        setContent {
            MicBridgeTheme {
                MainScreen(
                    prefs = prefs,
                    batteryOk = batteryOk,
                    micDenied = micDenied,
                    onConnect = ::connect,
                    onDisconnect = { MicService.stop(this) },
                    onToggleMute = { AppState.setMuted(!AppState.muted.value) },
                    onFixBattery = ::requestIgnoreBattery,
                    onOpenAppSettings = ::openAppSettings,
                    onSettingsChanged = ::restartIfRunning,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        batteryOk = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        if (hasMicPermission()) micDenied = false
    }

    private fun hasMicPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun connect() {
        val needed = buildList {
            if (!hasMicPermission()) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isEmpty()) MicService.start(this) else permissionLauncher.launch(needed.toTypedArray())
    }

    /** Mudou o modo / IP / redução de ruído com o app rodando: reinicia para aplicar. */
    private fun restartIfRunning() {
        if (AppState.running.value) {
            MicService.stop(this)
            window.decorView.postDelayed({ MicService.start(this) }, 400)
        }
    }

    @SuppressLint("BatteryLife") // app de uso pessoal: precisa rodar sem restrição para não cair
    private fun requestIgnoreBattery() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri())
        runCatching { startActivity(intent) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
    }
}
