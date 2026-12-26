package app.curetto.addons.mcpbridge.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.curetto.addon.api.AddonContract
import app.curetto.addons.R
import app.curetto.addons.mcpbridge.McpBridgeAddonHandler
import app.curetto.addons.mcpbridge.data.BridgePreferences
import app.curetto.addons.mcpbridge.data.CurettoIpcClient
import app.curetto.addons.mcpbridge.mcp.LoopbackHttpServer
import app.curetto.addons.mcpbridge.mcp.McpDispatcher
import app.curetto.addons.runtime.AddonHostPreferences
import app.curetto.addons.runtime.AddonLocaleHelper
import app.curetto.addons.runtime.AddonRuntimeState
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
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

/** Process-wide service state exposed through the add-on status payload. */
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

    @Volatile
    private var server: LoopbackHttpServer? = null

    private var startJob: Job? = null
    private var idleJob: Job? = null
    private var localeJob: Job? = null

    @Volatile
    private var lastActivityElapsedMs = 0L

    @Volatile
    private var idleTimeoutMs = BridgePreferences.DEFAULT_IDLE_TIMEOUT_MINUTES * 60_000L

    @Volatile
    private var activePort = BridgePreferences.DEFAULT_PORT

    @Volatile
    private var activeLocaleTag: String? = null

    override fun onCreate() {
        super.onCreate()
        preferences = BridgePreferences(applicationContext)
        ipcClient = CurettoIpcClient(applicationContext)
        activeLocaleTag = AddonHostPreferences.cachedHostLocaleTag()
        createNotificationChannel(this, activeLocaleTag)
        localeJob = serviceScope.launch {
            AddonHostPreferences(applicationContext).hostLocaleTag
                .filterNotNull()
                .distinctUntilChanged()
                .collect { localeTag ->
                    if (localeTag != AddonHostPreferences.cachedHostLocaleTag()) {
                        return@collect
                    }
                    if (localeTag == activeLocaleTag) return@collect
                    activeLocaleTag = localeTag
                    refreshLocalizedNotification(localeTag)
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return Service.START_NOT_STICKY
        }
        val localeTag = intent?.getStringExtra(AddonContract.EXTRA_LOCALE_TAG)
            ?.takeIf { it.isNotBlank() }
        if (localeTag != null) {
            AddonHostPreferences.updateHostLocaleTagAsync(applicationContext, localeTag)
            if (activeLocaleTag != localeTag) {
                activeLocaleTag = localeTag
                createNotificationChannel(this, activeLocaleTag)
            }
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(activePort, activeLocaleTag),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        if (server == null && startJob?.isActive != true) {
            startJob = serviceScope.launch { startServer() }
        }
        return Service.START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        val message = localizedContext().getString(R.string.service_error_timeout)
        AddonRuntimeState.markQuotaExhausted(message)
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
            AddonRuntimeState.clearQuotaExhausted()
            markActivity()
            getSystemService(NotificationManager::class.java)?.notify(
                NOTIFICATION_ID,
                buildNotification(port, activeLocaleTag)
            )
            idleJob?.cancel()
            idleJob = serviceScope.launch { monitorIdle() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val fallback = localizedContext().getString(R.string.service_error_start_failed)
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
        localeJob?.cancel()
        server?.stop()
        server = null
        serviceScope.cancel()
        BridgeRuntime.onStopped()
        stopForeground(Service.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun localizedContext(localeTag: String? = activeLocaleTag): Context =
        AddonLocaleHelper.localizedContext(this, localeTag)

    private suspend fun refreshLocalizedNotification(localeTag: String?) {
        withContext(Dispatchers.IO) {
            createNotificationChannel(this@BridgeMcpService, localeTag)
            if (server != null) {
                getSystemService(NotificationManager::class.java)?.notify(
                    NOTIFICATION_ID,
                    buildNotification(activePort, localeTag)
                )
            }
        }
    }

    private fun buildNotification(port: Int, localeTag: String?): Notification {
        val localized = localizedContext(localeTag)
        val stopIntent = Intent(this, BridgeMcpService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            STOP_REQUEST_CODE,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val hostIntent = Intent().apply {
            setClassName(HOST_PACKAGE_NAME, HOST_MAIN_ACTIVITY_NAME)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(AddonContract.EXTRA_OPEN_ADDON_PACKAGE, packageName)
            putExtra(AddonContract.EXTRA_OPEN_ADDON_ID, McpBridgeAddonHandler.ADDON_ID)
        }
        val openIntent = if (hostIntent.resolveActivity(packageManager) != null) {
            hostIntent
        } else {
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            OPEN_REQUEST_CODE,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(localized.getString(R.string.notification_title))
            .setContentText(
                localized.getString(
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
                localized.getString(R.string.notification_stop),
                stopPendingIntent
            )
            .build()
    }

    companion object {
        const val ACTION_STOP = "app.curetto.addons.mcpbridge.action.STOP"
        const val HOST_PACKAGE_NAME = "app.curetto.player"
        const val HOST_MAIN_ACTIVITY_NAME = "app.curetto.player.MainActivity"
        private const val NOTIFICATION_ID = 38420
        private const val CHANNEL_ID = "curetto_bridge_mcp"
        private const val STOP_REQUEST_CODE = 1
        private const val OPEN_REQUEST_CODE = 2

        fun stop(context: Context) {
            context.stopService(Intent(context, BridgeMcpService::class.java))
            BridgeRuntime.onStopped()
        }

        fun createNotificationChannel(context: Context, localeTag: String? = null) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val effectiveLocaleTag = localeTag ?: AddonHostPreferences.cachedHostLocaleTag()
            val localizedContext = AddonLocaleHelper.localizedContext(
                context,
                effectiveLocaleTag
            )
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
