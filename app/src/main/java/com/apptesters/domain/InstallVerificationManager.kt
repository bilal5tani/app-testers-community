package com.apptesters.domain

import android.content.Context
import com.apptesters.data.dto.TesterStatusDto
import com.apptesters.data.repository.AppsRepository
import com.apptesters.data.repository.TesterStatusRepository

/**
 * Logic layer coordinating on-device PackageManager checks with Supabase `tester_status`
 * and `app_testers` verification records.
 */
class InstallVerificationManager(
    private val testerStatusRepo: TesterStatusRepository = TesterStatusRepository(),
    private val appsRepo: AppsRepository = AppsRepository()
) {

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

        // Update dedicated `tester_status` table directly
        val tableRes = testerStatusRepo.upsertTesterStatus(
            appId = appId,
            packageName = info.packageName,
            isInstalled = info.isInstalled,
            versionName = info.versionName,
            versionCode = info.versionCode
        )

        // Also sync enrollment via RPC so `app_testers` and `tester_status` remain aligned
        val rpcRes = appsRepo.reportInstallStatus(
            appId = appId,
            installed = info.isInstalled,
            opened = opened
        )

        return if (tableRes.isSuccess || rpcRes.isSuccess) {
            Result.success(info)
        } else {
            Result.failure(
                tableRes.exceptionOrNull()
                    ?: rpcRes.exceptionOrNull()
                    ?: IllegalStateException("Could not update tester_status")
            )
        }
    }

    /** Loads `tester_status` rows for an app owner, indexed by tester_id. */
    suspend fun fetchOwnerStatuses(appId: String): Result<Map<String, TesterStatusDto>> =
        testerStatusRepo.getAppTesterStatuses(appId).map { list ->
            list.associateBy { it.testerId }
        }
}
