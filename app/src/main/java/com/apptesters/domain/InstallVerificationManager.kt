package com.apptesters.domain

import android.content.Context
import com.apptesters.data.SupabaseClientProvider
import com.apptesters.data.dto.TesterStatusDto
import com.apptesters.data.dto.TodayCheckInDto
import com.apptesters.data.repository.AppsRepository
import com.apptesters.data.repository.HomeRepository
import com.apptesters.data.repository.TesterStatusRepository
import io.github.jan.supabase.auth.auth

/**
 * Logic layer coordinating on-device PackageManager checks with Supabase `tester_status`
 * and `app_testers` verification records (both install and uninstall transitions).
 */
class InstallVerificationManager(
    private val testerStatusRepo: TesterStatusRepository = TesterStatusRepository(),
    private val appsRepo: AppsRepository = AppsRepository(),
    private val homeRepo: HomeRepository = HomeRepository()
) {

    companion object {
        private const val SYNC_COOLDOWN_MS = 180_000L
        private val lastAttemptCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Boolean, Long>>()

        fun clearSyncCache() {
            lastAttemptCache.clear()
        }
    }

    fun checkLocalInstall(context: Context, packageName: String): InstalledPackageInfo =
        AppInstallVerifier.verifyPackage(context, packageName)

    /**
     * Verifies app installation via Android PackageManager API and updates Supabase
     * `tester_status` (`install_state = 'Installed' | 'Not Installed'`) plus enrollment status.
     */
    suspend fun verifyAndSync(
        context: Context,
        appId: String,
        packageName: String,
        opened: Boolean = false
    ): Result<InstalledPackageInfo> {
        val info = AppInstallVerifier.verifyPackage(context, packageName)
        lastAttemptCache[appId] = info.isInstalled to System.currentTimeMillis()

        // Sync enrollment + tester_status via atomic RPC first
        val rpcRes = appsRepo.reportInstallStatus(
            appId = appId,
            installed = info.isInstalled,
            opened = opened
        )

        // Update version metadata on `tester_status` if installed or RPC fallback needed
        val tableRes = if (info.isInstalled || rpcRes.isFailure) {
            testerStatusRepo.upsertTesterStatus(
                appId = appId,
                packageName = info.packageName,
                isInstalled = info.isInstalled,
                versionName = info.versionName,
                versionCode = info.versionCode
            )
        } else {
            Result.success(Unit)
        }

        return if (rpcRes.isSuccess) {
            Result.success(info)
        } else if (tableRes.isSuccess) {
            Result.success(info)
        } else {
            Result.failure(
                rpcRes.exceptionOrNull()
                    ?: tableRes.exceptionOrNull()
                    ?: IllegalStateException("Could not update tester_status")
            )
        }
    }

    /**
     * Two-way sync for all active enrolled apps: pushes both new installs (`Installed`)
     * and uninstalls (`Not Installed`) whenever local state differs from server state,
     * guarded by a cooldown cache so a failed/unchanged row never causes a reload loop.
     */
    suspend fun syncAllActiveTests(context: Context, list: List<TodayCheckInDto>): Boolean {
        val now = System.currentTimeMillis()
        var anySynced = false
        for (ci in list) {
            val pkgInfo = checkLocalInstall(context, ci.packageName)
            if (pkgInfo.isInstalled != ci.installedVerified) {
                val cached = lastAttemptCache[ci.appId]
                if (cached != null && cached.first == pkgInfo.isInstalled && (now - cached.second) < SYNC_COOLDOWN_MS) {
                    continue
                }
                if (verifyAndSync(context, ci.appId, ci.packageName).isSuccess) {
                    anySynced = true
                }
            }
        }
        return anySynced
    }

    /** Loads active tests for the signed-in tester and performs two-way install/uninstall sync. */
    suspend fun syncFromHome(context: Context): Boolean {
        if (SupabaseClientProvider.client.auth.currentUserOrNull() == null) return false
        val home = homeRepo.getHome().getOrNull() ?: return false
        return syncAllActiveTests(context, home.todayCheckins)
    }

    /** Loads `tester_status` rows for an app owner, indexed by tester_id. */
    suspend fun fetchOwnerStatuses(appId: String): Result<Map<String, TesterStatusDto>> =
        testerStatusRepo.getAppTesterStatuses(appId).map { list ->
            list.associateBy { it.testerId }
        }
}
