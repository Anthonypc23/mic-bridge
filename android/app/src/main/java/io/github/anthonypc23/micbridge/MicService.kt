package io.github.anthonypc23.micbridge

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Serviço em primeiro plano (tipo microfone): captura o microfone e envia para o PC.
 * Com WakeLock + WifiLock, o Android não suspende o app nem o Wi-Fi com a tela apagada.
 */
class MicService : Service() {

    companion object {
        private const val TAG = "mic-bridge"
        private const val CHANNEL_ID = "streaming"
        private const val NOTIF_ID = 1
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val ACTION_TOGGLE_MUTE = "toggle_mute"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, MicService::class.java).setAction(ACTION_START))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, MicService::class.java).setAction(ACTION_STOP))
        }

        fun toggleMute(context: Context) {
            context.startService(Intent(context, MicService::class.java).setAction(ACTION_TOGGLE_MUTE))
        }
    }

    private var client: PcClient? = null
    private var controlThread: Thread? = null
    private var captureThread: Thread? = null
    @Volatile private var capturing = false
    private var wakeLock: PowerManager.WakeLock? = null
    private val wifiLocks = mutableListOf<WifiManager.WifiLock>()
    private var scope: CoroutineScope? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startStreaming()
            ACTION_STOP -> stopStreaming()
            ACTION_TOGGLE_MUTE -> AppState.setMuted(!AppState.muted.value)
            else -> stopSelf() // reinício pelo sistema sem pedido do usuário: não reabre o microfone
        }
        // Não pedir reinício automático: o Android não permite abrir o microfone
        // a partir do segundo plano, e o reinício falharia.
        return START_NOT_STICKY
    }

    private fun startStreaming() {
        createChannel()
        val notification = buildNotification(AppState.conn.value, AppState.muted.value)
        try {
            ServiceCompat.startForeground(
                this, NOTIF_ID, notification,
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
            )
        } catch (e: Exception) {
            Log.e(TAG, "startForeground falhou", e)
            AppState.setConn(ConnState.Error("Não foi possível iniciar: abra o app e tente de novo."))
            stopSelf()
            return
        }
        if (client != null) return // já rodando

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            AppState.setConn(ConnState.Error("Permissão do microfone negada."))
            stopStreaming()
            return
        }

        acquireLocks()
        val prefs = Prefs(this)
        val c = PcClient(
            deviceName = deviceName(),
            mode = { prefs.mode },
            manualIp = { prefs.manualIp },
            lastPcIp = { prefs.lastPcIp },
            saveLastPcIp = { prefs.lastPcIp = it },
            broadcastAddresses = ::broadcastAddresses,
            onState = AppState::setConn,
            log = { Log.i(TAG, it) },
        )
        client = c
        AppState.setRunning(true)
        controlThread = Thread({ c.run() }, "control").apply { start() }
        capturing = true
        captureThread = Thread({ captureLoop(c, prefs.noiseSuppression) }, "capture").apply { start() }

        // Mantém a notificação em dia com o status.
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main).also { s ->
            s.launch {
                combine(AppState.conn, AppState.muted) { conn, muted -> conn to muted }
                    .distinctUntilChanged()
                    .collect { (conn, muted) ->
                        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(conn, muted))
                    }
            }
        }
    }

    private fun stopStreaming() {
        scope?.cancel()
        scope = null
        capturing = false
        client?.stop()
        client = null
        AppState.setRunning(false)
        captureThread?.join(500)
        captureThread = null
        controlThread = null
        releaseLocks()
        AppState.setLevel(0f)
        if (AppState.conn.value !is ConnState.Error) AppState.setConn(ConnState.Idle)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (client != null) stopStreaming()
        super.onDestroy()
    }

    // ---------- Captura ----------

    @SuppressLint("MissingPermission")
    private fun captureLoop(c: PcClient, noiseSuppression: Boolean) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val source = if (noiseSuppression) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.MIC
        val chunk = Protocol.FRAMES_PER_PACKET * 2
        val buf = ByteArray(chunk)
        var levelCounter = 0
        var recorder: AudioRecord? = null
        try {
            while (capturing) {
                if (recorder == null) {
                    recorder = openRecorder(source) ?: run {
                        AppState.setConn(ConnState.Error("Não foi possível abrir o microfone."))
                        Thread.sleep(2000)
                        null
                    } ?: continue
                }
                var got = 0
                while (got < chunk && capturing) {
                    val n = recorder.read(buf, got, chunk - got)
                    if (n < 0) break
                    got += n
                }
                if (got < chunk) {
                    if (!capturing) break
                    Log.w(TAG, "Erro de leitura do microfone; reabrindo")
                    recorder.release()
                    recorder = null
                    continue
                }
                if (AppState.muted.value) buf.fill(0)
                c.sendAudio(buf, chunk)
                if (++levelCounter >= 5) { // ~20 atualizações por segundo
                    levelCounter = 0
                    AppState.setLevel(peakLevel(buf, chunk))
                }
            }
        } catch (_: InterruptedException) {
        } finally {
            runCatching { recorder?.stop() }
            recorder?.release()
        }
    }

    @SuppressLint("MissingPermission")
    private fun openRecorder(source: Int): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(Protocol.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val size = maxOf(min, Protocol.FRAMES_PER_PACKET * 2 * 8)
        for (src in listOf(source, MediaRecorder.AudioSource.MIC).distinct()) {
            val r = runCatching {
                AudioRecord(src, Protocol.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
            }.getOrNull() ?: continue
            if (r.state == AudioRecord.STATE_INITIALIZED) {
                r.startRecording()
                Log.i(TAG, "Microfone aberto (fonte $src, buffer $size)")
                return r
            }
            r.release()
        }
        return null
    }

    // ---------- Travas de energia / Wi-Fi ----------

    // WakeLock sem tempo limite de propósito: a transmissão dura o quanto o usuário quiser
    // e é liberada em stopStreaming(). Um tempo limite causaria exatamente as quedas que queremos evitar.
    @Suppress("DEPRECATION")
    @SuppressLint("WakelockTimeout")
    private fun acquireLocks() {
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mic-bridge:stream").apply {
            setReferenceCounted(false)
            acquire()
        }
        val wm = applicationContext.getSystemService(WifiManager::class.java)
        val modes = buildList {
            add(WifiManager.WIFI_MODE_FULL_HIGH_PERF)
            if (Build.VERSION.SDK_INT >= 29) add(WifiManager.WIFI_MODE_FULL_LOW_LATENCY)
        }
        for (m in modes) {
            runCatching {
                wm.createWifiLock(m, "mic-bridge:$m").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()?.let(wifiLocks::add)
        }
    }

    private fun releaseLocks() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        wifiLocks.forEach { if (it.isHeld) it.release() }
        wifiLocks.clear()
    }

    // ---------- Notificação ----------

    private fun createChannel() {
        val ch = NotificationChannel(CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun buildNotification(conn: ConnState, muted: Boolean): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val mute = PendingIntent.getService(this, 1, Intent(this, MicService::class.java).setAction(ACTION_TOGGLE_MUTE), flags)
        val stop = PendingIntent.getService(this, 2, Intent(this, MicService::class.java).setAction(ACTION_STOP), flags)
        val text = statusText(conn) + if (muted) " · MUDO" else ""
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(if (muted) R.drawable.ic_mic_off else R.drawable.ic_mic)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setColor(statusColorArgb(conn))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(if (muted) R.drawable.ic_mic else R.drawable.ic_mic_off, if (muted) "Ativar som" else "Mudo", mute)
            .addAction(R.drawable.ic_stop, "Parar", stop)
            .build()
    }

    // ---------- Utilidades ----------

    private fun deviceName(): String =
        Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() }
            ?: "${Build.MANUFACTURER} ${Build.MODEL}"

    /** Endereços de broadcast das redes atuais (ex.: 192.168.15.255). */
    private fun broadcastAddresses(): List<InetAddress> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.interfaceAddresses }
            .mapNotNull { it.broadcast }
    }.getOrDefault(emptyList())
}

fun statusText(conn: ConnState): String = when (conn) {
    ConnState.Idle -> "Parado"
    is ConnState.Searching -> when (conn.mode) {
        Mode.USB -> "Procurando o PC pelo cabo USB…"
        else -> "Procurando o PC…"
    }
    is ConnState.Connected -> buildString {
        append("Conectado a ${conn.pcName}")
        append(if (conn.via == Via.USB) " (USB)" else " (Wi-Fi)")
        conn.rttMs?.let { append(" · $it ms") }
    }
    ConnState.Reconnecting -> "Reconectando…"
    is ConnState.Error -> conn.message
}

/** Cores de status — as mesmas do ícone da bandeja no PC. */
fun statusColorArgb(conn: ConnState): Int = when (conn) {
    is ConnState.Connected -> 0xFF2ECC71.toInt()
    ConnState.Reconnecting -> 0xFFF5B041.toInt()
    is ConnState.Error -> 0xFFE74C3C.toInt()
    else -> 0xFF9E9E9E.toInt()
}
