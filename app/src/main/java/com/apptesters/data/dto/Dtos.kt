package com.apptesters.data.dto

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull

// Kotlin property names stay the same as before so the screens keep compiling;
// @SerialName points each one at the key the Supabase rpc functions really return.

/** Reads any JSON value (object, array, text) into a String, so `data` can stay a String. */
object JsonAsStringSerializer : KSerializer<String?> {
    override val descriptor = PrimitiveSerialDescriptor("JsonAsString", PrimitiveKind.STRING)
    override fun deserialize(decoder: Decoder): String? {
        val element = (decoder as? JsonDecoder)?.decodeJsonElement() ?: return decoder.decodeString()
        return if (element is JsonNull) null else element.toString()
    }
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    override fun serialize(encoder: Encoder, value: String?) {
        if (value == null) encoder.encodeNull() else encoder.encodeString(value)
    }
}

// ---------------------------------------------------------------- rpc_get_home
@Serializable
data class HomeResponseDto(
    @SerialName("active_tests_count") val activeTestsCount: Int = 0,
    val karma: Int = 0,
    @SerialName("can_list_app") val canListApp: Boolean? = null,
    @SerialName("pending_swaps_count") val pendingSwapsCount: Int = 0,
    @SerialName("active_swaps_count") val activeSwapsCount: Int = 0,
    @SerialName("my_apps") val myApps: List<HomeSummaryAppDto> = emptyList(),
    @SerialName("today") val todayCheckins: List<TodayCheckInDto> = emptyList(),
    @SerialName("needs_testers") val needsTesters: List<NeedsTesterAppDto> = emptyList(),
    @SerialName("unread_count") val unreadNotifications: Int = 0
) {
    /** First app the user owns (the Home card shows one). */
    val myApp: HomeSummaryAppDto? get() = myApps.firstOrNull()
}

@Serializable
data class HomeSummaryAppDto(
    val id: String,
    @SerialName("name") val title: String,
    @SerialName("icon_url") val iconUrl: String? = null,
    val status: String,
    @SerialName("qualified_days") val qualifiedDays: Int = 0,
    @SerialName("testers_needed") val testersNeeded: Int = 12,
    @SerialName("opted_in") val joinedCount: Int = 0,
    @SerialName("checked_in_today") val checkedInToday: Int = 0
)

@Serializable
data class TodayCheckInDto(
    @SerialName("app_id") val appId: String,
    @SerialName("name") val title: String,
    @SerialName("icon_url") val iconUrl: String? = null,
    @SerialName("package_name") val packageName: String,
    @SerialName("opt_in_url") val playStoreUrl: String,
    @SerialName("checked_today") val checkedInToday: Boolean = false,
    @SerialName("installed_verified") val installedVerified: Boolean = false,
    @SerialName("required_days") val requiredDays: Int = 14,
    val streak: Int = 0,
    @SerialName("days_done") val daysDone: Int = 0
)

@Serializable
data class NeedsTesterAppDto(
    val id: String,
    @SerialName("name") val title: String,
    @SerialName("icon_url") val iconUrl: String? = null,
    val category: String = "other",
    val status: String = "recruiting",
    @SerialName("testers_needed") val testersNeeded: Int = 12,
    @SerialName("qualified_days") val qualifiedDays: Int = 0,
    @SerialName("required_days") val requiredDays: Int = 14,
    @SerialName("spots_left") val spotsLeft: Int = 0,
    @SerialName("opted_in") val joinedCount: Int = 0,
    @SerialName("owner_name") val ownerName: String,
    @SerialName("owner_karma") val ownerKarma: Int = 0,
    @SerialName("owner_active_today") val ownerActiveToday: Boolean = false,
    @SerialName("owner_is_online") val ownerIsOnline: Boolean = false,
    @SerialName("owner_last_seen_at") val ownerLastSeenAt: String? = null
)

// ---------------------------------------------------------------- rpc_discover
@Serializable
data class DiscoverAppDto(
    val id: String,
    @SerialName("name") val title: String,
    @SerialName("icon_url") val iconUrl: String? = null,
    val category: String = "other",
    val description: String? = null,
    val status: String = "recruiting",
    @SerialName("testers_needed") val testersNeeded: Int = 12,
    @SerialName("qualified_days") val qualifiedDays: Int = 0,
    @SerialName("required_days") val requiredDays: Int = 14,
    @SerialName("spots_left") val spotsLeft: Int = 0,
    @SerialName("opted_in") val joinedCount: Int = 0,
    @SerialName("owner_name") val ownerName: String,
    @SerialName("owner_avatar") val ownerAvatar: String? = null,
    @SerialName("owner_karma") val ownerKarma: Int = 0,
    @SerialName("owner_active_today") val ownerActiveToday: Boolean = false,
    @SerialName("owner_is_online") val ownerIsOnline: Boolean = false,
    @SerialName("owner_last_seen_at") val ownerLastSeenAt: String? = null,
    @SerialName("listed_at") val createdAt: String = "",
    /** null = not enrolled; otherwise joined / dropped / completed / removed */
    @SerialName("my_status") val myStatus: String? = null,
    @SerialName("is_owner") val isOwner: Boolean = false,
    @SerialName("my_waitlisted") val myWaitlisted: Boolean = false,
    val faces: List<TesterFaceDto> = emptyList()
)

// ---------------------------------------------------------------- rpc_get_app_detail
@Serializable
data class AppDetailResponseDto(
    val app: AppInfoDto,
    val owner: OwnerInfoDto,
    @SerialName("is_owner") val isOwner: Boolean = false,
    @SerialName("my_enrollment") val myEnrollment: MyEnrollmentDto? = null,
    /** null, "pending" or "denied" - the tester's request to rejoin after leaving */
    @SerialName("my_rejoin") val myRejoin: String? = null,
    @SerialName("my_waitlisted") val myWaitlisted: Boolean = false,
    @SerialName("waitlist_count") val waitlistCount: Int = 0,
    @SerialName("tester_faces") val testerFaces: List<TesterFaceDto> = emptyList()
)

@Serializable
data class AppInfoDto(
    val id: String,
    @SerialName("owner_id") val ownerId: String,
    @SerialName("name") val title: String,
    @SerialName("package_name") val packageName: String,
    @SerialName("opt_in_url") val playStoreUrl: String,
    @SerialName("group_url") val googleGroupUrl: String,
    @SerialName("uses_community_group") val usesCommunityGroup: Boolean = false,
    @SerialName("icon_url") val iconUrl: String? = null,
    val category: String = "other",
    val description: String? = null,
    @SerialName("test_instructions") val testInstructions: String? = null,
    @SerialName("test_login_hint") val testLoginHint: String? = null,
    val status: String,
    @SerialName("testers_needed") val testersNeeded: Int = 12,
    @SerialName("spots_left") val spotsLeft: Int = 0,
    @SerialName("opted_in") val joinedCount: Int = 0,
    @SerialName("qualified_days") val qualifiedDays: Int = 0,
    @SerialName("required_days") val requiredDays: Int = 14
)

@Serializable
data class OwnerInfoDto(
    val id: String,
    @SerialName("display_name") val displayName: String,
    val username: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val karma: Int = 0,
    @SerialName("active_today") val activeToday: Boolean = false,
    @SerialName("is_online") val isOnline: Boolean = false,
    @SerialName("last_seen_at") val lastSeenAt: String? = null
)

@Serializable
data class MyEnrollmentDto(
    val status: String,
    @SerialName("joined_at") val joinedAt: String,
    @SerialName("installed_verified") val installedVerified: Boolean = false,
    @SerialName("installed_at") val installedAt: String? = null,
    @SerialName("last_opened_at") val lastOpenedAt: String? = null,
    val streak: Int = 0,
    @SerialName("days_done") val daysDone: Int = 0,
    @SerialName("checked_today") val checkedToday: Boolean = false
)

@Serializable
data class TesterFaceDto(
    val id: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("avatar_url") val avatarUrl: String? = null
)

// ---------------------------------------------------------------- rpc_get_app_progress (owner only)
@Serializable
data class AppProgressResponseDto(
    @SerialName("app_id") val appId: String,
    val name: String = "",
    val status: String = "",
    @SerialName("group_url") val groupUrl: String? = null,
    @SerialName("qualified_days") val qualifiedDays: Int = 0,
    @SerialName("required_days") val requiredDays: Int = 14,
    @SerialName("testers_needed") val testersNeeded: Int = 12,
    @SerialName("opted_in") val joinedCount: Int = 0,
    @SerialName("installed_count") val installedCount: Int? = null,
    @SerialName("checked_in_today") val checkedInToday: Int = 0,
    val testers: List<ProgressTesterDto> = emptyList(),
    @SerialName("rejoin_requests") val rejoinRequests: List<RejoinRequestDto> = emptyList()
)

@Serializable
data class RejoinRequestDto(
    @SerialName("tester_id") val testerId: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("requested_at") val requestedAt: String = ""
)

@Serializable
data class ProgressTesterDto(
    @SerialName("tester_id") val testerId: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val status: String,
    @SerialName("joined_at") val joinedAt: String,
    @SerialName("installed_verified") val installedVerified: Boolean = false,
    @SerialName("install_state") val installState: String? = null,
    @SerialName("installed_version_name") val installedVersionName: String? = null,
    @SerialName("installed_version_code") val installedVersionCode: Long? = null,
    @SerialName("installed_at") val installedAt: String? = null,
    @SerialName("last_opened_at") val lastOpenedAt: String? = null,
    val streak: Int = 0,
    @SerialName("days_done") val daysDone: Int = 0,
    @SerialName("checked_today") val checkedInToday: Boolean = false,
    @SerialName("missed_streak") val missedStreak: Int = 0,
    /** last 14 days, oldest first; true = checked in */
    val pattern: List<Boolean> = emptyList()
)

@Serializable
data class TesterStatusDto(
    val id: String? = null,
    @SerialName("app_id") val appId: String,
    @SerialName("tester_id") val testerId: String,
    @SerialName("package_name") val packageName: String,
    @SerialName("install_state") val installState: String = "Pending",
    @SerialName("installed_version_name") val installedVersionName: String? = null,
    @SerialName("installed_version_code") val installedVersionCode: Long? = null,
    @SerialName("verified_at") val verifiedAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null
)

@Serializable
data class TesterEmailDto(
    @SerialName("tester_id") val testerId: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("play_email") val playEmail: String
)

// ---------------------------------------------------------------- rpc_get_profile
@Serializable
data class ProfileResponseDto(
    val profile: UserProfileDto,
    val private: PrivateProfileDto? = null,
    @SerialName("my_apps") val myApps: List<MyListedAppDto> = emptyList(),
    val stats: UserStatsDto,
    val history: List<HistoryItemDto> = emptyList()
)

@Serializable
data class UserProfileDto(
    val id: String,
    val username: String? = null,
    @SerialName("display_name") val displayName: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val bio: String? = null,
    @SerialName("is_public") val isPublic: Boolean = true,
    @SerialName("show_history") val showHistory: Boolean = true,
    @SerialName("find_by_email") val findByEmail: Boolean = false,
    val karma: Int = 0,
    val theme: String = "system",
    val language: String = "en"
)

@Serializable
data class PrivateProfileDto(
    @SerialName("play_email") val playEmail: String? = null,
    @SerialName("device_model") val deviceModel: String? = null,
    @SerialName("android_version") val androidVersion: String? = null
)

@Serializable
data class MyListedAppDto(
    val id: String,
    @SerialName("name") val title: String,
    @SerialName("icon_url") val iconUrl: String? = null,
    val status: String,
    @SerialName("qualified_days") val qualifiedDays: Int = 0,
    @SerialName("testers_needed") val testersNeeded: Int = 12
)

@Serializable
data class UserStatsDto(
    @SerialName("apps_tested") val appsTested: Int = 0,
    @SerialName("best_streak") val bestStreak: Int = 0,
    val karma: Int = 0,
    @SerialName("testers_received") val testersReceived: Int = 0
)

@Serializable
data class HistoryItemDto(
    @SerialName("app_id") val appId: String,
    @SerialName("name") val title: String,
    @SerialName("icon_url") val iconUrl: String? = null,
    val status: String,
    @SerialName("joined_at") val joinedAt: String,
    @SerialName("days_done") val daysDone: Int = 0
)

// ---------------------------------------------------------------- rpc_list_notifications
@Serializable
data class NotificationDto(
    val id: String,
    @SerialName("type") val event: String,
    val title: String = "",
    val body: String = "",
    /** JSON text, e.g. {"route":"app/<id>/progress"} */
    @Serializable(with = JsonAsStringSerializer::class) val data: String? = null,
    @SerialName("read_at") val readAt: String? = null,
    @SerialName("created_at") val createdAt: String
)

// ---------------------------------------------------------------- small results
@Serializable
data class CheckInResultDto(
    val day: String,
    val already: Boolean = false,
    val streak: Int = 0,
    @SerialName("days_done") val daysDone: Int = 0
)

@Serializable
data class NotificationPrefsDto(
    val remind: Boolean = true,
    @SerialName("streak_risk") val streakRisk: Boolean = true,
    @SerialName("new_apps") val newApps: Boolean = true,
    @SerialName("session_nearing_complete") val sessionNearingComplete: Boolean = true,
    @SerialName("tester_joined") val testerJoined: Boolean = true,
    @SerialName("tester_missed") val testerMissed: Boolean = true,
    @SerialName("reached_target") val reachedTarget: Boolean = true,
    @SerialName("period_complete") val periodComplete: Boolean = true,
    val weekly: Boolean = false,
    @SerialName("remind_at") val remindAt: String = "20:00:00"
)

// ---------------------------------------------------------------- rpc_get_leaderboard
@Serializable
data class LeaderboardResponseDto(
    val filter: String = "all",
    @SerialName("total_testers") val totalTesters: Int = 0,
    @SerialName("has_more") val hasMore: Boolean? = null,
    val me: LeaderboardEntryDto? = null,
    val entries: List<LeaderboardEntryDto> = emptyList(),
    @SerialName("test_back_recommendations") val testBackRecommendations: List<TestBackAppDto> = emptyList()
)

@Serializable
data class LeaderboardEntryDto(
    @SerialName("user_id") val userId: String,
    @SerialName("display_name") val displayName: String,
    val username: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val rank: Int = 0,
    val xp: Int = 0,
    val streak: Int = 0,
    @SerialName("best_app_streak") val bestAppStreak: Int = 0,
    val karma: Int = 0,
    @SerialName("apps_completed") val appsCompleted: Int = 0,
    @SerialName("active_tests") val activeTests: Int = 0,
    @SerialName("total_check_ins") val totalCheckIns: Int = 0,
    @SerialName("test_backs") val testBacks: Int = 0,
    @SerialName("active_today") val activeToday: Boolean = false,
    @SerialName("is_online") val isOnline: Boolean = false,
    @SerialName("last_seen_at") val lastSeenAt: String? = null,
    val tier: String = "Starter",
    @SerialName("is_me") val isMe: Boolean = false,
    @SerialName("points_to_next_rank") val pointsToNextRank: Int = 0
)

@Serializable
data class TestBackAppDto(
    @SerialName("app_id") val appId: String,
    @SerialName("app_name") val appName: String,
    @SerialName("icon_url") val iconUrl: String? = null,
    val category: String = "other",
    @SerialName("testers_needed") val testersNeeded: Int = 12,
    @SerialName("spots_left") val spotsLeft: Int = 0,
    @SerialName("joined_count") val joinedCount: Int = 0,
    @SerialName("owner_id") val ownerId: String,
    @SerialName("owner_name") val ownerName: String,
    @SerialName("owner_avatar") val ownerAvatar: String? = null
)

// ---------------------------------------------------------------- rpc_get_community_config
@Serializable
data class CommunityGroupConfigDto(
    @SerialName("group_name") val groupName: String,
    @SerialName("group_url") val groupUrl: String,
    @SerialName("group_email") val groupEmail: String,
    @SerialName("joined_community_group") val joinedCommunityGroup: Boolean = false
)

// ---------------------------------------------------------------- rpc_get_swap_hub
@Serializable
data class SwapHubResponseDto(
    @SerialName("my_karma") val myKarma: Int = 0,
    @SerialName("required_days") val requiredDays: Int = 14,
    @SerialName("completed_swaps_count") val completedSwapsCount: Int = 0,
    @SerialName("candidates_has_more") val candidatesHasMore: Boolean? = null,
    @SerialName("my_apps") val myApps: List<SwapMyAppDto> = emptyList(),
    val candidates: List<SwapCandidateDto> = emptyList(),
    val incoming: List<SwapRequestItemDto> = emptyList(),
    val outgoing: List<SwapRequestItemDto> = emptyList(),
    val active: List<SwapRequestItemDto> = emptyList(),
    val completed: List<SwapRequestItemDto> = emptyList()
)

@Serializable
data class SwapMyAppDto(
    val id: String,
    val name: String,
    @SerialName("icon_url") val iconUrl: String? = null,
    val status: String = "recruiting",
    @SerialName("testers_needed") val testersNeeded: Int = 12,
    @SerialName("spots_left") val spotsLeft: Int = 0,
    @SerialName("joined_count") val joinedCount: Int = 0
)

@Serializable
data class SwapCandidateDto(
    @SerialName("app_id") val appId: String,
    @SerialName("app_name") val appName: String,
    @SerialName("icon_url") val iconUrl: String? = null,
    val category: String = "other",
    val status: String = "recruiting",
    @SerialName("testers_needed") val testersNeeded: Int = 12,
    @SerialName("spots_left") val spotsLeft: Int = 0,
    @SerialName("joined_count") val joinedCount: Int = 0,
    @SerialName("owner_id") val ownerId: String,
    @SerialName("owner_name") val ownerName: String,
    @SerialName("owner_username") val ownerUsername: String? = null,
    @SerialName("owner_avatar") val ownerAvatar: String? = null,
    @SerialName("owner_karma") val ownerKarma: Int = 0,
    @SerialName("is_online") val isOnline: Boolean = false,
    @SerialName("last_seen_at") val lastSeenAt: String? = null,
    @SerialName("active_today") val activeToday: Boolean = false,
    @SerialName("owner_testing_mine") val ownerTestingMine: Boolean = false
)

@Serializable
data class SwapRequestItemDto(
    val id: String,
    val status: String,
    val note: String? = null,
    @SerialName("karma_reward") val karmaReward: Int = 3,
    @SerialName("karma_awarded") val karmaAwarded: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("accepted_at") val acceptedAt: String? = null,
    @SerialName("completed_at") val completedAt: String? = null,
    @SerialName("required_days") val requiredDays: Int = 14,
    @SerialName("partner_id") val partnerId: String,
    @SerialName("partner_name") val partnerName: String,
    @SerialName("partner_username") val partnerUsername: String? = null,
    @SerialName("partner_avatar") val partnerAvatar: String? = null,
    @SerialName("partner_karma") val partnerKarma: Int = 0,
    @SerialName("partner_is_online") val partnerIsOnline: Boolean = false,
    @SerialName("partner_last_seen_at") val partnerLastSeenAt: String? = null,
    @SerialName("my_app_id") val myAppId: String,
    @SerialName("my_app_name") val myAppName: String,
    @SerialName("my_app_icon") val myAppIcon: String? = null,
    @SerialName("partner_app_id") val partnerAppId: String,
    @SerialName("partner_app_name") val partnerAppName: String,
    @SerialName("partner_app_icon") val partnerAppIcon: String? = null,
    @SerialName("partner_app_pkg") val partnerAppPkg: String = "",
    @SerialName("my_days_done") val myDaysDone: Int = 0,
    @SerialName("my_installed") val myInstalled: Boolean = false,
    @SerialName("my_checked_today") val myCheckedToday: Boolean = false,
    @SerialName("partner_days_done") val partnerDaysDone: Int = 0,
    @SerialName("partner_installed") val partnerInstalled: Boolean = false,
    @SerialName("partner_checked_today") val partnerCheckedToday: Boolean = false
)

