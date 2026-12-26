package io.github.adkimsm.cirno.ui.utils

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import io.github.adkimsm.cirno.binder.BinderService
import java.io.File
import java.security.MessageDigest

object ApkSignatureVerifier {
    fun verify(context: Context, apkFile: File): Boolean {
        val installedFingerprint = getInstalledCertSha256(context) ?: return false
        val apkFingerprint = getApkCertSha256(context, apkFile) ?: return false
        return installedFingerprint == apkFingerprint
    }

    fun hasMatchingSignature(context: Context, packageName: String): Boolean {
        val currentFingerprint = getInstalledCertSha256(context) ?: return false
        val targetFingerprint = getInstalledCertSha256(context, packageName) ?: return false
        return currentFingerprint == targetFingerprint
    }

    private fun getInstalledCertSha256(context: Context, packageName: String = context.packageName): String? {
        return try {
            val packageInfo = if (packageName == context.packageName) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    context.packageManager.getPackageInfo(
                        packageName,
                        PackageManager.GET_SIGNING_CERTIFICATES
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageInfo(
                        packageName,
                        PackageManager.GET_SIGNATURES
                    )
                }
            } else {
                try {
                    BinderService.getPackageInfoForSignature(packageName, Process.myUserHandle().hashCode())
                } catch (_: IllegalStateException) {
                    null
                }
            } ?: return null
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo.signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                packageInfo.signatures
            }
            val signature = signatures?.firstOrNull() ?: return null
            sha256Hex(signature.toByteArray())
        } catch (_: Exception) {
            null
        }
    }

    private fun getApkCertSha256(context: Context, apkFile: File): String? {
        return try {
            val packageInfo = context.packageManager.getPackageArchiveInfo(
                apkFile.path,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    PackageManager.GET_SIGNING_CERTIFICATES
                } else {
                    @Suppress("DEPRECATION")
                    PackageManager.GET_SIGNATURES
                }
            ) ?: return null
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo.signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                packageInfo.signatures
            }
            val signature = signatures?.firstOrNull() ?: return null
            sha256Hex(signature.toByteArray())
        } catch (_: Exception) {
            null
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
