package app.curetto.addons

import android.app.Application
import app.curetto.addons.mcpbridge.service.BridgeMcpService

class AddonsApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        BridgeMcpService.createNotificationChannel(this)
    }
}
