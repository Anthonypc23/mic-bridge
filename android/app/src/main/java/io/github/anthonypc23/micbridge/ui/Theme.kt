package io.github.anthonypc23.micbridge.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** Cores de status — iguais às do ícone na bandeja do PC. */
object StatusColors {
    val Waiting = Color(0xFF9E9E9E)
    val Connected = Color(0xFF2ECC71)
    val Reconnecting = Color(0xFFF5B041)
    val Error = Color(0xFFE74C3C)
}

private val Seed = Color(0xFF2E7D5B)

@Composable
fun MicBridgeTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    // Material You: no Android 12+ as cores seguem o papel de parede.
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme(primary = Color(0xFF7DDBA8), secondary = Color(0xFFB4CCBC))
        else -> lightColorScheme(primary = Seed, secondary = Color(0xFF4E6355))
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
