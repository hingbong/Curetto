package app.curetto.mcpbridge

import android.app.Application
import app.curetto.mcpbridge.service.BridgeMcpService

class BridgeApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        BridgeMcpService.createNotificationChannel(this)
    }
}
