package io.github.anthonypc23.micbridge.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.anthonypc23.micbridge.AppState
import io.github.anthonypc23.micbridge.BuildConfig
import io.github.anthonypc23.micbridge.ConnState
import io.github.anthonypc23.micbridge.Mode
import io.github.anthonypc23.micbridge.Prefs
import io.github.anthonypc23.micbridge.R
import io.github.anthonypc23.micbridge.Via

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    prefs: Prefs,
    batteryOk: Boolean,
    micDenied: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onToggleMute: () -> Unit,
    onFixBattery: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onSettingsChanged: () -> Unit,
) {
    val conn by AppState.conn.collectAsState()
    val running by AppState.running.collectAsState()
    val muted by AppState.muted.collectAsState()
    val level by AppState.level.collectAsState()

    Scaffold { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("mic-bridge", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)

            StatusCard(conn, running, muted)

            if (running) LevelMeter(if (muted) 0f else level)

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = if (running) onDisconnect else onConnect,
                    modifier = Modifier.weight(1f).height(56.dp),
                    colors = if (running) {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer)
                    } else ButtonDefaults.buttonColors(),
                ) {
                    Icon(painterResource(if (running) R.drawable.ic_stop else R.drawable.ic_mic), null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (running) "Desconectar" else "Conectar", style = MaterialTheme.typography.titleMedium)
                }
                if (running) {
                    FilledTonalButton(onClick = onToggleMute, modifier = Modifier.height(56.dp)) {
                        Icon(painterResource(if (muted) R.drawable.ic_mic_off else R.drawable.ic_mic), null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (muted) "Mudo" else "Som")
                    }
                }
            }

            if (micDenied) {
                WarningCard(
                    "Sem permissão do microfone",
                    "Permita o acesso ao microfone nas configurações do app.",
                    "Abrir configurações", onOpenAppSettings,
                )
            }
            if (!batteryOk) {
                WarningCard(
                    "Economia de bateria ativa",
                    "O Android pode cortar a conexão com a tela apagada. Permita que o mic-bridge rode sem restrições.",
                    "Permitir", onFixBattery,
                )
            }

            ConnectionSettings(prefs, onSettingsChanged)

            Text(
                "v${BuildConfig.VERSION_NAME} · protocolo v${io.github.anthonypc23.micbridge.Protocol.VERSION}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

@Composable
private fun StatusCard(conn: ConnState, running: Boolean, muted: Boolean) {
    val target = when {
        muted && conn is ConnState.Connected -> StatusColors.Waiting
        conn is ConnState.Connected -> StatusColors.Connected
        conn is ConnState.Reconnecting -> StatusColors.Reconnecting
        conn is ConnState.Error -> StatusColors.Error
        else -> StatusColors.Waiting
    }
    val color by animateColorAsState(target, tween(300), label = "status")
    val (title, subtitle) = when (conn) {
        ConnState.Idle -> "Desconectado" to "Toque em Conectar para usar o microfone do celular no PC."
        is ConnState.Searching -> "Procurando o PC…" to when (conn.mode) {
            Mode.USB -> "Ligue o cabo USB com a depuração USB ativa e o mic-bridge aberto no PC."
            Mode.WIFI -> "Abra o mic-bridge no PC e use a mesma rede."
            Mode.AUTO -> "Abra o mic-bridge no PC. Funciona pelo Wi-Fi ou pelo cabo USB."
        }
        is ConnState.Connected -> (if (muted) "Conectado · mudo" else "Conectado") to buildString {
            append(conn.pcName)
            append(if (conn.via == Via.USB) " · USB" else " · Wi-Fi (${conn.address})")
            conn.rttMs?.let { append(" · $it ms") }
        }
        ConnState.Reconnecting -> "Reconectando…" to "A conexão caiu. Tentando de novo automaticamente."
        is ConnState.Error -> "Erro" to conn.message
    }

    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(if (muted && running) R.drawable.ic_mic_off else R.drawable.ic_mic),
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(34.dp),
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun LevelMeter(level: Float) {
    // Escala "perceptiva": sons baixos também mexem a barra.
    val shown by animateFloatAsState(kotlin.math.sqrt(level).coerceIn(0f, 1f), tween(80), label = "level")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Nível do microfone", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LinearProgressIndicator(
            progress = { shown },
            modifier = Modifier.fillMaxWidth().height(10.dp).clip(CircleShape),
            color = if (level > 0.9f) StatusColors.Error else StatusColors.Connected,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            drawStopIndicator = {},
        )
    }
}

@Composable
private fun WarningCard(title: String, text: String, action: String, onAction: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onAction, modifier = Modifier.align(Alignment.End)) { Text(action) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectionSettings(prefs: Prefs, onChanged: () -> Unit) {
    var mode by remember { mutableStateOf(prefs.mode) }
    var ip by remember { mutableStateOf(prefs.manualIp) }
    var savedIp by remember { mutableStateOf(prefs.manualIp) }
    var noise by remember { mutableStateOf(prefs.noiseSuppression) }
    val focus = LocalFocusManager.current

    fun commitIp() {
        if (ip.trim() != savedIp) {
            prefs.manualIp = ip
            savedIp = ip.trim()
            onChanged()
        }
    }

    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Conexão", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

            val options = listOf(Mode.AUTO to "Automático", Mode.WIFI to "Wi-Fi", Mode.USB to "USB")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                options.forEachIndexed { i, (m, label) ->
                    SegmentedButton(
                        selected = mode == m,
                        onClick = {
                            if (mode != m) {
                                mode = m
                                prefs.mode = m
                                onChanged()
                            }
                        },
                        shape = SegmentedButtonDefaults.itemShape(i, options.size),
                    ) { Text(label) }
                }
            }
            Text(
                when (mode) {
                    Mode.AUTO -> "Usa o cabo USB se estiver conectado; senão, o Wi-Fi."
                    Mode.WIFI -> "Encontra o PC sozinho na rede local."
                    Mode.USB -> "Mais estável. Precisa da depuração USB ativa no celular."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (mode != Mode.USB) {
                OutlinedTextField(
                    value = ip,
                    onValueChange = { ip = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("IP do PC (opcional)") },
                    placeholder = { Text("automático") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { commitIp(); focus.clearFocus() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { if (!it.isFocused) commitIp() },
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Redução de ruído e eco", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Usa o processamento de voz do celular.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = noise, onCheckedChange = {
                    noise = it
                    prefs.noiseSuppression = it
                    onChanged()
                })
            }
        }
    }
}
