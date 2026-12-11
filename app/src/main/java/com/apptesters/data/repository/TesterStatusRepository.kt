package com.apptesters.data.repository

import com.apptesters.data.SupabaseClientProvider
import com.apptesters.data.dto.TesterStatusDto
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import java.time.Instant

/**
 * Direct repository for the Supabase `tester_status` table (`app_id`, `tester_id`, `install_state`).
 * Reflects `'Installed'`, `'Not Installed'`, or `'Pending'` states for app owners.
 */
class TesterStatusRepository {
    private val client get() = SupabaseClientProvider.client

    suspend fun upsertTesterStatus(
        appId: String,
        packageName: String,
        isInstalled: Boolean,
        versionName: String? = null,
        versionCode: Long? = null
    ): Result<Unit> = runCatching {
        val userId = client.auth.currentUserOrNull()?.id
            ?: throw IllegalStateException("Not authenticated")
        val state = if (isInstalled) "Installed" else "Not Installed"
        val row = TesterStatusDto(
            appId = appId,
            testerId = userId,
            packageName = packageName.trim(),
            installState = state,
            installedVersionName = versionName,
            installedVersionCode = versionCode,
            verifiedAt = if (isInstalled) Instant.now().toString() else null
        )
        client.from("tester_status").upsert(row) {
            onConflict = "app_id,tester_id"
        }
    }

    suspend fun getAppTesterStatuses(appId: String): Result<List<TesterStatusDto>> = runCatching {
        client.from("tester_status").select(
            Columns.list(
                "id",
                "app_id",
                "tester_id",
                "package_name",
                "install_state",
                "installed_version_name",
                "installed_version_code",
                "verified_at",
                "updated_at"
            )
        ) {
            filter { eq("app_id", appId) }
            limit(200)
        }.decodeList<TesterStatusDto>()
    }
}
