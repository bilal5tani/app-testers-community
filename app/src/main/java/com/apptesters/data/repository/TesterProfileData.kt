package com.apptesters.data.repository

import com.apptesters.data.SupabaseClientProvider
import com.apptesters.domain.AppError
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class TesterProfileDto(
    val profile: TesterInfoDto,
    val stats: TesterStatsDto = TesterStatsDto(),
    @SerialName("with_you") val withYou: List<TesterAppDto> = emptyList()
)

@Serializable
data class TesterInfoDto(
    val id: String,
    val username: String? = null,
    @SerialName("display_name") val displayName: String = "",
    val bio: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val karma: Int = 0,
    @SerialName("is_online") val isOnline: Boolean = false,
    @SerialName("last_seen_at") val lastSeenAt: String? = null
)

@Serializable
data class TesterStatsDto(
    @SerialName("apps_tested") val appsTested: Int = 0,
    @SerialName("best_streak") val bestStreak: Int = 0,
    val karma: Int = 0
)

@Serializable
data class TesterAppDto(
    @SerialName("app_id") val appId: String,
    val name: String = "",
    @SerialName("icon_url") val iconUrl: String? = null,
    val status: String = "",
    @SerialName("days_done") val daysDone: Int = 0
)

/** Public-safe view of another user, for a developer looking at one of their testers. */
class TesterProfileRepository {
    suspend fun get(userId: String): Result<TesterProfileDto> = runCatching {
        try {
            SupabaseClientProvider.client.postgrest
                .rpc("rpc_get_tester_profile", buildJsonObject { put("p_user_id", userId) })
                .decodeAs<TesterProfileDto>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: AppError) {
            throw e
        } catch (e: Exception) {
            throw AppError.fromMessage(e.message)
        }
    }
}
