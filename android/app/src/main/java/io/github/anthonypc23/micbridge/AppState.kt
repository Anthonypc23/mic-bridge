package io.github.anthonypc23.micbridge

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface ConnState {
    data object Idle : ConnState
    data class Searching(val mode: Mode) : ConnState
    data class Connected(val pcName: String, val via: Via, val address: String, val rttMs: Int? = null) : ConnState
    data object Reconnecting : ConnState
    data class Error(val message: String) : ConnState
}

enum class Mode { AUTO, WIFI, USB }

/** Estado compartilhado entre o serviço e a tela (mesmo processo). */
object AppState {
    private val _conn = MutableStateFlow<ConnState>(ConnState.Idle)
    val conn: StateFlow<ConnState> = _conn.asStateFlow()

    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()

    /** O serviço está ativo (capturando e tentando conectar). */
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    fun setConn(s: ConnState) { _conn.value = s }
    fun setRunning(r: Boolean) { _running.value = r }
    fun setLevel(v: Float) { _level.value = v }
    fun setMuted(m: Boolean) { _muted.value = m }
}

/** Preferências salvas no aparelho. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("mic-bridge", Context.MODE_PRIVATE)

    var mode: Mode
        get() = runCatching { Mode.valueOf(sp.getString("mode", Mode.AUTO.name)!!) }.getOrDefault(Mode.AUTO)
        set(v) = sp.edit { putString("mode", v.name) }

    /** IP do PC digitado à mão (vazio = descoberta automática). */
    var manualIp: String
        get() = sp.getString("manual_ip", "") ?: ""
        set(v) = sp.edit { putString("manual_ip", v.trim()) }

    var noiseSuppression: Boolean
        get() = sp.getBoolean("noise_suppression", true)
        set(v) = sp.edit { putBoolean("noise_suppression", v) }

    /** Último IP em que o PC foi encontrado (acelera a reconexão). */
    var lastPcIp: String
        get() = sp.getString("last_pc_ip", "") ?: ""
        set(v) = sp.edit { putString("last_pc_ip", v) }
}
