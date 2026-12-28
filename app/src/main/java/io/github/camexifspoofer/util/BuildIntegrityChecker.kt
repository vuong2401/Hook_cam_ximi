// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.util

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import io.github.camexifspoofer.BuildConfig
import java.security.MessageDigest
import java.util.Locale

enum class IntegrityStatus {
    OFFICIAL,             // Khớp packageName + khớp chữ ký SHA-256 chính chủ
    SELF_BUILT_OR_DEBUG,  // Bản debug hoặc tự build từ source (chưa nhúng OFFICIAL_SIGNING_SHA256)
    TAMPERED_PACKAGE,     // Bị đổi packageName khỏi io.github.camexifspoofer
    UNOFFICIAL_SIGNATURE  // Bản release có OFFICIAL_SIGNING_SHA256 nhưng chữ ký thực tế sai khác (repack/mod)
}

data class IntegrityReport(
    val status: IntegrityStatus,
    val actualSha256: String,
    val packageName: String
)

object BuildIntegrityChecker {
    private const val OFFICIAL_PACKAGE = "io.github.camexifspoofer"

    fun verify(context: Context): IntegrityReport {
        val pkg = context.packageName
        val actualSha = getSigningCertSha256(context)
        val expectedSha = BuildConfig.OFFICIAL_SIGNING_SHA256
            .replace(":", "")
            .trim()
            .uppercase(Locale.US)

        val status = when {
            pkg != OFFICIAL_PACKAGE -> IntegrityStatus.TAMPERED_PACKAGE
            BuildConfig.DEBUG || expectedSha.isEmpty() -> IntegrityStatus.SELF_BUILT_OR_DEBUG
            actualSha.equals(expectedSha, ignoreCase = true) -> IntegrityStatus.OFFICIAL
            else -> IntegrityStatus.UNOFFICIAL_SIGNATURE
        }
        return IntegrityReport(status, actualSha, pkg)
    }

    fun formatShortSha256(sha256: String): String {
        val normalized = sha256.trim().uppercase(Locale.US)
        if (normalized.isEmpty()) return "N/A"
        if (normalized.length <= 16) return normalized
        return "${normalized.take(8)}…${normalized.takeLast(8)}"
    }

    private fun getSigningCertSha256(context: Context): String {
        return try {
            val pkgInfo = getPackageInfoCompat(context)
            val signingInfo = pkgInfo.signingInfo ?: return ""
            val signers = if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
            val certBytes = signers?.firstOrNull()?.toByteArray() ?: return ""
            val digest = MessageDigest.getInstance("SHA-256").digest(certBytes)
            digest.joinToString("") { "%02X".format(Locale.US, it) }
        } catch (_: Throwable) {
            ""
        }
    }

    @Suppress("DEPRECATION")
    private fun getPackageInfoCompat(context: Context): PackageInfo {
        val pm = context.packageManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }
    }
}
