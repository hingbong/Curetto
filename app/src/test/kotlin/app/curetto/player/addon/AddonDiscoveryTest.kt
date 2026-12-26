package app.curetto.player.addon

import app.curetto.addon.api.AddonDescriptor
import app.curetto.addon.api.AddonStatus
import app.curetto.player.core.model.AddonStartFailureReason
import app.curetto.player.core.model.AddonStartResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonDiscoveryTest {
    @Test
    fun aggregatesMultiplePackagesAndAddonsDeterministically() {
        val alphaStatus = AddonStatus(isRunning = true, statusLabel = "Running")
        val betaStatus = AddonStatus(isRunning = false, statusLabel = "Idle")
        val discovered = listOf(
            DiscoveredAddon(
                packageName = "pkg.beta",
                descriptor = AddonDescriptor(addonId = "second"),
                status = betaStatus
            ),
            DiscoveredAddon(
                packageName = "pkg.alpha",
                descriptor = AddonDescriptor(addonId = "zebra"),
                status = alphaStatus
            ),
            DiscoveredAddon(
                packageName = "pkg.alpha",
                descriptor = AddonDescriptor(addonId = "alpha")
            )
        )

        val result = AddonDiscovery.aggregate(discovered)

        assertEquals(
            listOf("pkg.alpha/alpha", "pkg.alpha/zebra", "pkg.beta/second"),
            result.map { "${it.packageName}/${it.addonId}" }
        )
        assertEquals(alphaStatus, result[1].status)
        assertEquals(betaStatus, result[2].status)
        assertNull(result[0].status)
        assertTrue(result.all { it.isAvailable && !it.isForceStopped })
    }

    @Test
    fun deduplicatesByPackageAndAddonIdKeepingFirstOccurrence() {
        val firstStatus = AddonStatus(statusLabel = "first")
        val secondStatus = AddonStatus(statusLabel = "second")
        val discovered = listOf(
            DiscoveredAddon(
                packageName = "pkg.alpha",
                descriptor = AddonDescriptor(addonId = "shared", name = "First name"),
                status = firstStatus
            ),
            DiscoveredAddon(
                packageName = "pkg.alpha",
                descriptor = AddonDescriptor(addonId = "shared", name = "Second name"),
                status = secondStatus
            ),
            DiscoveredAddon(
                packageName = "pkg.other",
                descriptor = AddonDescriptor(addonId = "shared", name = "Other package")
            )
        )

        val result = AddonDiscovery.aggregate(discovered)

        assertEquals(2, result.size)
        assertEquals("pkg.alpha", result[0].packageName)
        assertEquals("First name", result[0].descriptor.name)
        assertEquals(firstStatus, result[0].status)
        assertEquals("pkg.other", result[1].packageName)
    }

    @Test
    fun propagatesForceStoppedFlagAndDerivesAvailability() {
        val stopped = DiscoveredAddon(
            packageName = "pkg.stopped",
            descriptor = AddonDescriptor(addonId = "one"),
            isForceStopped = true,
            status = null
        )
        val available = DiscoveredAddon(
            packageName = "pkg.available",
            descriptor = AddonDescriptor(addonId = "two"),
            isForceStopped = false,
            status = AddonStatus(isRunning = true)
        )

        val result = AddonDiscovery.aggregate(listOf(stopped, available))

        assertEquals(2, result.size)
        assertEquals("pkg.available", result[0].packageName)
        assertTrue(result[0].isAvailable)
        assertFalse(result[0].isForceStopped)
        assertEquals("pkg.stopped", result[1].packageName)
        assertFalse(result[1].isAvailable)
        assertTrue(result[1].isForceStopped)
        assertNull(result[1].status)
    }

    @Test
    fun filtersIncompatibleDescriptorsAndRetainsCompatibleOnes() {
        val discovered = listOf(
            DiscoveredAddon(
                packageName = "pkg.alpha",
                descriptor = AddonDescriptor(
                    addonId = "requires_two",
                    apiVersion = 2,
                    minHostApiVersion = 2
                )
            ),
            DiscoveredAddon(
                packageName = "pkg.alpha",
                descriptor = AddonDescriptor(addonId = "baseline")
            )
        )

        val hostV1 = AddonDiscovery.aggregate(discovered, hostApiVersion = 1)
        assertEquals(listOf("baseline"), hostV1.map { it.addonId })

        val hostV2 = AddonDiscovery.aggregate(discovered, hostApiVersion = 2)
        assertEquals(listOf("baseline", "requires_two"), hostV2.map { it.addonId })
    }

    @Test
    fun mapsStartFailuresToTypedReasonsAndPreservesDetail() {
        assertEquals(
            AddonStartResult.Failed(
                reason = AddonStartFailureReason.PERMISSION_DENIED,
                detail = "missing permission"
            ),
            mapStartFailure(SecurityException("missing permission"))
        )
        assertEquals(
            AddonStartResult.Failed(
                reason = AddonStartFailureReason.INVALID_STATE,
                detail = "bad state"
            ),
            mapStartFailure(IllegalStateException("bad state"))
        )
        assertEquals(
            AddonStartResult.Failed(
                reason = AddonStartFailureReason.UNKNOWN,
                detail = "unexpected"
            ),
            mapStartFailure(RuntimeException("unexpected"))
        )
    }
}
