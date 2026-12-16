package app.curetto.mcpbridge.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.curetto.mcpbridge.R
import app.curetto.mcpbridge.data.BridgePreferences
import app.curetto.mcpbridge.data.CurettoIpcClient
import app.curetto.mcpbridge.mcp.LoopbackHttpServer
import app.curetto.mcpbridge.mcp.McpDispatcher
import app.curetto.mcpbridge.ui.BridgeActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BridgeServiceState(
    val isRunning: Boolean = false,
    val port: Int = BridgePreferences.DEFAULT_PORT,
    val remainingMs: Long = 0L,
    val error: String? = null
)

/** Process-wide service state observed by [app.curetto.mcpbridge.ui.BridgeScreen]. */
object BridgeRuntime {
    private val _state = MutableStateFlow(BridgeServiceState())
    val state: StateFlow<BridgeServiceState> = _state.asStateFlow()

    internal fun onStarted(port: Int, remainingMs: Long) {
        _state.value = BridgeServiceState(
            isRunning = true,
            port = port,
            remainingMs = remainingMs,
            error = null
        )
    }

    internal fun onCountdown(remainingMs: Long) {
        _state.update { current ->
            if (current.isRunning) current.copy(remainingMs = remainingMs) else current
        }
    }

    internal fun onStopped() {
        _state.update { current -> current.copy(isRunning = false, remainingMs = 0L) }
    }

    internal fun onError(message: String) {
        _state.value = BridgeServiceState(isRunning = false, error = message)
    }
}

/**
 * Short-lived dataSync foreground service running the loopback MCP endpoint.
 * It stops itself after the configured idle timeout without a valid request and exposes a
 * "Stop Now" notification action.
 */
class BridgeMcpService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var preferences: BridgePreferences
    private lateinit var ipcClient: CurettoIpcClient
    private var server: LoopbackHttpServer? = null
    private var startJob: Job? = null
    private var idleJob: Job? = null

    @Volatile
    private var lastActivityElapsedMs = 0L

    @Volatile
    private var idleTimeoutMs = BridgePreferences.DEFAULT_IDLE_TIMEOUT_MINUTES * 60_000L
    private var activePort = BridgePreferences.DEFAULT_PORT

    override fun onCreate() {
        super.onCreate()
        preferences = BridgePreferences(applicationContext)
        ipcClient = CurettoIpcClient(applicationContext)
        createNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return Service.START_NOT_STICKY
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(activePort),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        if (server == null && startJob?.isActive != true) {
            startJob = serviceScope.launch { startServer() }
        }
        return Service.START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        val message = ContextCompat.getContextForLanguage(this)
            .getString(R.string.service_error_timeout)
        BridgeRuntime.onError(message)
        stopSelf()
    }

    private suspend fun startServer() {
        try {
            val port = preferences.currentPort()
            val token = preferences.ensureBearerToken()
            val idleTimeoutMinutes = preferences.currentIdleTimeoutMinutes()
            activePort = port
            idleTimeoutMs = idleTimeoutMinutes * 60_000L
            val dispatcher = McpDispatcher(ipcClient)
            val newServer = withContext(Dispatchers.IO) {
                LoopbackHttpServer(
                    port = port,
                    bearerToken = token,
                    dispatcher = dispatcher,
                    onValidMcpRequest = { markActivity() }
                ).also { it.start() }
            }
            server = newServer
            markActivity()
            getSystemService(NotificationManager::class.java)?.notify(
                NOTIFICATION_ID,
                buildNotification(port)
            )
            idleJob?.cancel()
            idleJob = serviceScope.launch { monitorIdle() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val fallback = ContextCompat.getContextForLanguage(this)
                .getString(R.string.service_error_start_failed)
            BridgeRuntime.onError(e.message ?: fallback)
            stopSelf()
        }
    }

    private fun markActivity() {
        lastActivityElapsedMs = SystemClock.elapsedRealtime()
        if (server != null) {
            BridgeRuntime.onStarted(activePort, idleTimeoutMs)
        }
    }

    private suspend fun monitorIdle() {
        while (currentCoroutineContext().isActive) {
            delay(1_000L)
            val elapsed = SystemClock.elapsedRealtime() - lastActivityElapsedMs
            val remaining = (idleTimeoutMs - elapsed).coerceAtLeast(0L)
            BridgeRuntime.onCountdown(remaining)
            if (remaining <= 0L) {
                stopSelf()
                return
            }
        }
    }

    override fun onDestroy() {
        idleJob?.cancel()
        startJob?.cancel()
        server?.stop()
        server = null
        serviceScope.cancel()
        BridgeRuntime.onStopped()
        stopForeground(Service.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(port: Int): Notification {
        val localizedContext = ContextCompat.getContextForLanguage(this)
        val stopIntent = Intent(this, BridgeMcpService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            STOP_REQUEST_CODE,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = Intent(this, BridgeActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            OPEN_REQUEST_CODE,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(localizedContext.getString(R.string.notification_title))
            .setContentText(
                localizedContext.getString(
                    R.string.notification_text,
                    "http://127.0.0.1:$port/mcp"
                )
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openPendingIntent)
            .addAction(
                0,
                localizedContext.getString(R.string.notification_stop),
                stopPendingIntent
            )
            .build()
    }

    companion object {
        const val ACTION_STOP = "app.curetto.mcpbridge.action.STOP"
        private const val NOTIFICATION_ID = 38420
        private const val CHANNEL_ID = "curetto_bridge_mcp"
        private const val STOP_REQUEST_CODE = 1
        private const val OPEN_REQUEST_CODE = 2

        fun start(context: Context) {
            val intent = Intent(context, BridgeMcpService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BridgeMcpService::class.java))
        }

        fun createNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java)
            val localizedContext = ContextCompat.getContextForLanguage(context)
            val channel = NotificationChannel(
                CHANNEL_ID,
                localizedContext.getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = localizedContext.getString(
                    R.string.notification_channel_description
                )
                setShowBadge(false)
            }
            manager?.createNotificationChannel(channel)
        }
    }
}
