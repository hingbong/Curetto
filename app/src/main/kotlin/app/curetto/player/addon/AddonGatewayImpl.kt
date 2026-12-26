package app.curetto.player.addon

import android.app.ForegroundServiceStartNotAllowedException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import app.curetto.addon.api.AddonActionResponse
import app.curetto.addon.api.AddonCodec
import app.curetto.addon.api.AddonContract
import app.curetto.addon.api.AddonDescriptor
import app.curetto.addon.api.AddonStatus
import app.curetto.player.core.model.AddonGateway
import app.curetto.player.core.model.AddonStartFailureReason
import app.curetto.player.core.model.AddonStartResult
import app.curetto.player.core.model.AppLanguageGateway
import app.curetto.player.core.model.InstalledAddon
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Discovers signature-verified companion add-on providers and drives them over the
 * ContentProvider `call` protocol defined by [AddonContract].
 */
@Singleton
class AddonGatewayImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val signatureVerifier: AddonSignatureVerifier,
    private val packageMonitor: AddonPackageMonitor,
    private val appLanguageGateway: AppLanguageGateway
) : AddonGateway {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()
    private val discoveryPreferences =
        context.getSharedPreferences(DISCOVERY_PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val lastKnownDescriptors = loadCachedDescriptors()
    private val _addons = MutableStateFlow<List<InstalledAddon>>(emptyList())

    override val addons: StateFlow<List<InstalledAddon>> = _addons.asStateFlow()

    init {
        packageMonitor.start {
            scope.launch {
                refreshAddons()
            }
        }
    }

    override suspend fun refreshAddons() {
        withContext(Dispatchers.IO) {
            refreshMutex.withLock {
                refreshAddonsLocked()
            }
        }
    }

    override suspend fun getStatus(packageName: String, addonId: String): Result<AddonStatus> =
        withContext(Dispatchers.IO) {
            runProviderCall(packageName) { authority ->
                val extras = Bundle().apply {
                    putString(AddonContract.EXTRA_ADDON_ID, addonId)
                    putString(AddonContract.EXTRA_LOCALE_TAG, resolveLocaleTag(null))
                }
                val json = callForJson(authority, AddonContract.METHOD_STATUS, extras)
                AddonCodec.decode<AddonStatus>(json)
            }
        }

    override suspend fun performAction(
        packageName: String,
        addonId: String,
        actionId: String,
        input: String?
    ): Result<AddonActionResponse> = withContext(Dispatchers.IO) {
        runProviderCall(packageName) { authority ->
            val extras = Bundle().apply {
                putString(AddonContract.EXTRA_ADDON_ID, addonId)
                putString(AddonContract.EXTRA_LOCALE_TAG, resolveLocaleTag(null))
                putString(AddonContract.EXTRA_ACTION_ID, actionId)
                if (input != null) {
                    putString(AddonContract.EXTRA_INPUT, input)
                }
            }
            val json = callForJson(authority, AddonContract.METHOD_ACTION, extras)
            AddonCodec.decode<AddonActionResponse>(json)
        }
    }

    override suspend fun stopAddon(packageName: String, addonId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runProviderCall(packageName) { authority ->
                val extras = Bundle().apply {
                    putString(AddonContract.EXTRA_ADDON_ID, addonId)
                    putString(AddonContract.EXTRA_LOCALE_TAG, resolveLocaleTag(null))
                }
                callProvider(authority, AddonContract.METHOD_STOP, extras)
                    ?: throw IllegalStateException(
                        nullResultMessage(AddonContract.METHOD_STOP, authority)
                    )
                Unit
            }
        }

    override fun startAddonService(
        packageName: String,
        serviceClassName: String,
        localeTag: String?
    ): AddonStartResult {
        val intent = Intent()
            .setComponent(ComponentName(packageName, serviceClassName))
            .putExtra(AddonContract.EXTRA_LOCALE_TAG, resolveLocaleTag(localeTag))
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                startForegroundServiceOnS(intent)
            } else {
                startForegroundServiceLegacy(intent)
            }
        } catch (error: RuntimeException) {
            mapStartFailure(error)
        }
    }

    private fun refreshAddonsLocked() {
        val endpoints = try {
            queryProviderEndpoints()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            return
        }
        val localeTag = resolveLocaleTag(null)
        val discovered = mutableListOf<DiscoveredAddon>()
        val activePackages = HashSet<String>()
        for (endpoint in endpoints) {
            val packageName = endpoint.packageName
            activePackages += packageName
            try {
                if (!signatureVerifier.isTrustedPackage(packageName)) {
                    removeDescriptors(packageName)
                    continue
                }
                val forceStoppedBeforeFetch = readForceStopped(packageName)
                if (forceStoppedBeforeFetch == null) {
                    removeDescriptors(packageName)
                    continue
                }
                val descriptors = fetchDescriptors(endpoint.authority, localeTag)
                if (descriptors == null) {
                    if (forceStoppedBeforeFetch) {
                        appendForceStoppedEntries(discovered, packageName)
                        activePackages += packageName
                    } else {
                        removeDescriptors(packageName)
                    }
                    continue
                }
                // A successful provider call wakes the package, so re-read FLAG_STOPPED
                // instead of trusting the stale snapshot taken before the IPC.
                val forceStopped = readForceStopped(packageName)
                if (forceStopped == null) {
                    removeDescriptors(packageName)
                    continue
                }
                storeDescriptors(packageName, descriptors)
                for (descriptor in descriptors) {
                    val status = if (forceStopped) {
                        null
                    } else {
                        fetchStatus(endpoint.authority, descriptor.addonId, localeTag)
                    }
                    discovered += DiscoveredAddon(
                        packageName = packageName,
                        descriptor = descriptor,
                        isForceStopped = forceStopped,
                        status = status
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                removeDescriptors(packageName)
            }
        }
        for (packageName in lastKnownDescriptors.keys.toList()) {
            if (packageName in activePackages) continue
            if (!signatureVerifier.isTrustedPackage(packageName)) {
                removeDescriptors(packageName)
                continue
            }
            when (readForceStopped(packageName)) {
                true -> {
                    appendForceStoppedEntries(discovered, packageName)
                    activePackages += packageName
                }
                null -> removeDescriptors(packageName)
                false -> removeDescriptors(packageName)
            }
        }
        lastKnownDescriptors.keys.retainAll(activePackages)
        _addons.value = AddonDiscovery.aggregate(discovered)
    }

    private fun appendForceStoppedEntries(
        discovered: MutableList<DiscoveredAddon>,
        packageName: String
    ) {
        val cached = lastKnownDescriptors[packageName] ?: return
        for (descriptor in cached) {
            discovered += DiscoveredAddon(
                packageName = packageName,
                descriptor = descriptor,
                isForceStopped = true,
                status = null
            )
        }
    }

    private fun queryProviderEndpoints(): List<ProviderEndpoint> {
        val intent = Intent(AddonContract.ACTION_ADDON)
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.queryIntentContentProviders(
                intent,
                PackageManager.ResolveInfoFlags.of(0L)
            )
        } else {
            queryProviderEndpointsLegacy(intent)
        }
        val authorityByPackage = LinkedHashMap<String, String>()
        for (resolveInfo in resolveInfos) {
            val providerInfo = resolveInfo.providerInfo ?: continue
            val packageName = providerInfo.packageName ?: continue
            val rawAuthority = providerInfo.authority ?: continue
            if (packageName.isBlank() || rawAuthority.isBlank()) continue
            val authority = rawAuthority.substringBefore(';').trim()
            if (authority.isEmpty()) continue
            authorityByPackage.putIfAbsent(packageName, authority)
        }
        return authorityByPackage.map { (packageName, authority) ->
            ProviderEndpoint(packageName = packageName, authority = authority)
        }
    }

    @Suppress("DEPRECATION")
    private fun queryProviderEndpointsLegacy(intent: Intent): List<ResolveInfo> =
        context.packageManager.queryIntentContentProviders(intent, 0)

    private fun readForceStopped(packageName: String): Boolean? {
        val applicationInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getApplicationInfo(
                    packageName,
                    PackageManager.ApplicationInfoFlags.of(0L)
                )
            } else {
                getLegacyApplicationInfo(packageName)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        return (applicationInfo.flags and ApplicationInfo.FLAG_STOPPED) != 0
    }

    @Suppress("DEPRECATION")
    private fun getLegacyApplicationInfo(packageName: String): ApplicationInfo =
        context.packageManager.getApplicationInfo(packageName, 0)

    private fun fetchDescriptors(authority: String, localeTag: String): List<AddonDescriptor>? =
        try {
            val extras = Bundle().apply {
                putString(AddonContract.EXTRA_LOCALE_TAG, localeTag)
            }
            val json = callForJson(authority, AddonContract.METHOD_LIST_ADDONS, extras)
            AddonCodec.decodeDescriptorList(json)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    private fun fetchStatus(authority: String, addonId: String, localeTag: String): AddonStatus? =
        try {
            val extras = Bundle().apply {
                putString(AddonContract.EXTRA_ADDON_ID, addonId)
                putString(AddonContract.EXTRA_LOCALE_TAG, localeTag)
            }
            val json = callForJson(authority, AddonContract.METHOD_STATUS, extras)
            AddonCodec.decode<AddonStatus>(json)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    private fun resolveAuthority(packageName: String): String? =
        queryProviderEndpoints().firstOrNull { it.packageName == packageName }?.authority

    private fun <T> runProviderCall(packageName: String, block: (String) -> T): Result<T> {
        if (!signatureVerifier.isTrustedPackage(packageName)) {
            return Result.failure(
                SecurityException(
                    "Add-on package is not signed with the host certificate: $packageName"
                )
            )
        }
        val authority = try {
            resolveAuthority(packageName)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return Result.failure(error)
        }
        if (authority == null) {
            return Result.failure(
                IllegalStateException("No add-on provider found for package $packageName")
            )
        }
        return try {
            Result.success(block(authority))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private fun callForJson(authority: String, method: String, extras: Bundle): String {
        val result = callProvider(authority, method, extras)
            ?: throw IllegalStateException(nullResultMessage(method, authority))
        return result.getString(AddonContract.RESULT_JSON)
            ?: throw IllegalStateException(
                "Add-on provider returned no payload for $method ($authority)"
            )
    }

    private fun callProvider(authority: String, method: String, extras: Bundle): Bundle? =
        context.contentResolver.call(
            Uri.parse("content://$authority"),
            method,
            null,
            extras
        )

    private fun nullResultMessage(method: String, authority: String): String =
        "Add-on provider returned no result for $method ($authority)"

    private fun resolveLocaleTag(explicitLocaleTag: String?): String {
        val explicit = explicitLocaleTag?.takeIf { it.isNotBlank() }
        if (explicit != null) return explicit
        val appLanguageTag = appLanguageGateway.currentLanguage().languageTag
        if (!appLanguageTag.isNullOrBlank()) return appLanguageTag
        val locales = context.resources.configuration.locales
        if (locales != null && !locales.isEmpty) {
            val tag = locales[0]?.toLanguageTag()
            if (!tag.isNullOrBlank()) return tag
        }
        return Locale.getDefault().toLanguageTag()
    }

    private fun loadCachedDescriptors(): HashMap<String, List<AddonDescriptor>> {
        val result = HashMap<String, List<AddonDescriptor>>()
        for ((key, value) in discoveryPreferences.all) {
            if (key.isBlank() || value !is String) continue
            val descriptors = runCatching {
                AddonCodec.decodeDescriptorList(value)
            }.getOrNull() ?: continue
            if (descriptors.isNotEmpty()) {
                result[key] = descriptors
            }
        }
        return result
    }

    private fun storeDescriptors(packageName: String, descriptors: List<AddonDescriptor>) {
        lastKnownDescriptors[packageName] = descriptors
        discoveryPreferences.edit()
            .putString(packageName, AddonCodec.encodeDescriptorList(descriptors))
            .apply()
    }

    private fun removeDescriptors(packageName: String) {
        lastKnownDescriptors.remove(packageName)
        discoveryPreferences.edit().remove(packageName).apply()
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun startForegroundServiceOnS(intent: Intent): AddonStartResult = try {
        ContextCompat.startForegroundService(context, intent)
        AddonStartResult.Started
    } catch (error: ForegroundServiceStartNotAllowedException) {
        AddonStartResult.Failed(
            reason = AddonStartFailureReason.NOT_ALLOWED_IN_BACKGROUND,
            detail = error.message
        )
    }

    private fun startForegroundServiceLegacy(intent: Intent): AddonStartResult {
        ContextCompat.startForegroundService(context, intent)
        return AddonStartResult.Started
    }

    private data class ProviderEndpoint(val packageName: String, val authority: String)

    private companion object {
        const val DISCOVERY_PREFERENCES_NAME = "curetto_addon_discovery"
    }
}
