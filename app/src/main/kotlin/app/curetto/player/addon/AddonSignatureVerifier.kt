package app.curetto.player.addon

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.os.Build
import android.os.Process
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Verifies that an IPC caller or companion add-on package is signed with the host certificate.
 *
 * Uses [PackageManager.GET_SIGNING_CERTIFICATES] so it works on API 29-37 without relying on the
 * deprecated `GET_SIGNATURES` flag.
 */
@Singleton
class AddonSignatureVerifier @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun isTrustedCaller(callerUid: Int): Boolean {
        val ownUid = Process.myUid()
        if (callerUid == ownUid) return true
        return try {
            context.packageManager.checkSignatures(callerUid, ownUid) ==
                PackageManager.SIGNATURE_MATCH
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    fun isTrustedPackage(packageName: String): Boolean {
        if (packageName == context.packageName) return true
        val packageManager = context.packageManager
        return try {
            val ownDigests = signingDigests(packageManager, context.packageName)
            val otherDigests = signingDigests(packageManager, packageName)
            ownDigests.any(otherDigests::contains)
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun signingDigests(packageManager: PackageManager, packageName: String): Set<String> {
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(
                packageName,
                PackageManager.PackageInfoFlags.of(
                    PackageManager.GET_SIGNING_CERTIFICATES.toLong()
                )
            )
        } else {
            getLegacyPackageInfo(packageManager, packageName)
        }
        return extractDigests(packageInfo)
    }

    private fun extractDigests(packageInfo: PackageInfo): Set<String> {
        val signingInfo: SigningInfo = packageInfo.signingInfo ?: return emptySet()
        val apkSigners = signingInfo.apkContentsSigners
        val signers = if (apkSigners != null && apkSigners.isNotEmpty()) {
            apkSigners
        } else {
            signingInfo.signingCertificateHistory
        }
        if (signers == null || signers.isEmpty()) return emptySet()
        return signers.mapTo(HashSet()) { signature ->
            sha256Hex(signature.toByteArray())
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append(HEX_DIGITS[value ushr 4])
                append(HEX_DIGITS[value and 0x0F])
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun getLegacyPackageInfo(
        packageManager: PackageManager,
        packageName: String
    ): PackageInfo = packageManager.getPackageInfo(
        packageName,
        PackageManager.GET_SIGNING_CERTIFICATES
    )

    private companion object {
        const val HEX_DIGITS = "0123456789abcdef"
    }
}
