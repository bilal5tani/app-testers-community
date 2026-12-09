package com.apptesters.domain

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.net.toUri

data class InstalledPackageInfo(
    val packageName: String,
    val isInstalled: Boolean,
    val versionName: String? = null,
    val versionCode: Long? = null
)

/**
 * Verifies whether a tested app package is installed on the tester's device using
 * Android's PackageManager API + Play-Policy-compliant launcher <queries> intent visibility.
 * Never requires QUERY_ALL_PACKAGES.
 */
object AppInstallVerifier {

    fun verifyPackage(context: Context, packageName: String): InstalledPackageInfo {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return InstalledPackageInfo(packageName = pkg, isInstalled = false)

        val pm = context.packageManager
        val pkgInfo = getPackageInfoCompat(pm, pkg)
        if (pkgInfo != null) {
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
            return InstalledPackageInfo(
                packageName = pkg,
                isInstalled = true,
                versionName = pkgInfo.versionName,
                versionCode = code
            )
        }

        val launchable = runCatching {
            val launchIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setPackage(pkg)
            }
            @Suppress("DEPRECATION")
            val matches = pm.queryIntentActivities(launchIntent, 0)
            matches.isNotEmpty() || pm.getLaunchIntentForPackage(pkg) != null
        }.getOrDefault(false)

        return InstalledPackageInfo(packageName = pkg, isInstalled = launchable)
    }

    private fun getPackageInfoCompat(pm: PackageManager, packageName: String): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, 0)
        }
    }.getOrNull()

    fun isAppInstalled(context: Context, packageName: String): Boolean =
        verifyPackage(context, packageName).isInstalled

    fun launchApp(context: Context, packageName: String): Boolean {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return false
        return runCatching {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun openExternalUrl(context: Context, url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { trimmed.toUri() }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") return false
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
