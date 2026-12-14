package com.apptesters.data.repository

import com.apptesters.data.AppConfig
import com.apptesters.data.SupabaseClientProvider
import com.apptesters.data.dto.AppDetailResponseDto
import com.apptesters.data.dto.AppProgressResponseDto
import com.apptesters.data.dto.CheckInResultDto
import com.apptesters.data.dto.CommunityGroupConfigDto
import com.apptesters.data.dto.DiscoverAppDto
import com.apptesters.data.dto.HomeResponseDto
import com.apptesters.data.dto.LeaderboardResponseDto
import com.apptesters.data.dto.NotificationDto
import com.apptesters.data.dto.NotificationPrefsDto
import com.apptesters.data.dto.ProfileResponseDto
import com.apptesters.data.dto.SwapHubResponseDto
import com.apptesters.data.dto.TesterEmailDto
import com.apptesters.domain.AppError
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Runs an rpc call and turns any failure into an AppError (cancellation passes through). */
private inline fun <T> guarded(block: () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: AppError) {
    throw e
} catch (e: Exception) {
    throw AppError.fromMessage(e.message)
}

private val postgrest get() = SupabaseClientProvider.client.postgrest

class HomeRepository {
    suspend fun getHome(): Result<HomeResponseDto> = runCatching {
        guarded { postgrest.rpc("rpc_get_home").decodeAs<HomeResponseDto>() }
    }

    /** Idempotent: a second tap on the same day returns already = true. */
    suspend fun checkIn(appId: String, note: String? = null): Result<CheckInResultDto> = runCatching {
        guarded {
            postgrest.rpc("rpc_check_in", buildJsonObject {
                put("p_app_id", appId)
                put("p_note", note)
            }).decodeAs<CheckInResultDto>()
        }
    }
}

class AppsRepository {
    suspend fun discover(
        query: String? = null, category: String? = null, limit: Int = 20, offset: Int = 0
    ): Result<List<DiscoverAppDto>> = runCatching {
        guarded {
            postgrest.rpc("rpc_discover", buildJsonObject {
                put("p_q", query)
                put("p_category", category)
                put("p_limit", limit)
                put("p_offset", offset)
            }).decodeAs<List<DiscoverAppDto>>()
        }
    }

    suspend fun getAppDetail(appId: String): Result<AppDetailResponseDto> = runCatching {
        guarded {
            postgrest.rpc("rpc_get_app_detail", buildJsonObject { put("p_app_id", appId) })
                .decodeAs<AppDetailResponseDto>()
        }
    }

    suspend fun joinApp(appId: String): Result<Unit> = runCatching {
        guarded { postgrest.rpc("rpc_join_app", buildJsonObject { put("p_app_id", appId) }); Unit }
    }

    suspend fun joinWaitlist(appId: String): Result<Unit> = runCatching {
        guarded { postgrest.rpc("rpc_join_waitlist", buildJsonObject { put("p_app_id", appId) }); Unit }
    }

    suspend fun leaveWaitlist(appId: String): Result<Unit> = runCatching {
        guarded { postgrest.rpc("rpc_leave_waitlist", buildJsonObject { put("p_app_id", appId) }); Unit }
    }

    suspend fun leaveApp(appId: String): Result<Unit> = runCatching {
        guarded { postgrest.rpc("rpc_leave_app", buildJsonObject { put("p_app_id", appId) }); Unit }
    }

    suspend fun requestRejoin(appId: String): Result<Unit> = runCatching {
        guarded { postgrest.rpc("rpc_request_rejoin", buildJsonObject { put("p_app_id", appId) }); Unit }
    }

    suspend fun deleteApp(appId: String): Result<Unit> = runCatching {
        guarded { postgrest.rpc("rpc_delete_app", buildJsonObject { put("p_app_id", appId) }); Unit }
    }

    suspend fun createApp(
        title: String,
        packageName: String,
        playStoreUrl: String,
        googleGroupUrl: String,
        iconUrl: String? = null,
        category: String = "other",
        description: String? = null,
        testersNeeded: Int = 12,
        usesCommunityGroup: Boolean = false,
        testInstructions: String? = null,
        testLoginHint: String? = null
    ): Result<Unit> = runCatching {
        guarded {
            try {
                postgrest.rpc("rpc_create_app", buildJsonObject {
                    put("p_name", title)
                    put("p_package_name", packageName)
                    put("p_category", category)
                    put("p_description", description)
                    put("p_icon_url", iconUrl)
                    put("p_opt_in_url", playStoreUrl)
                    put("p_group_url", googleGroupUrl)
                    put("p_testers_needed", testersNeeded)
                    put("p_uses_community_group", usesCommunityGroup)
                    put("p_test_instructions", testInstructions)
                    put("p_test_login_hint", testLoginHint)
                })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                if (msg.contains("p_test_instructions") || msg.contains("p_uses_community_group") || msg.contains("Could not find the function")) {
                    postgrest.rpc("rpc_create_app", buildJsonObject {
                        put("p_name", title)
                        put("p_package_name", packageName)
                        put("p_category", category)
                        put("p_description", description)
                        put("p_icon_url", iconUrl)
                        put("p_opt_in_url", playStoreUrl)
                        put("p_group_url", googleGroupUrl)
                        put("p_testers_needed", testersNeeded)
                    })
                } else {
                    throw e
                }
            }
            Unit
        }
    }

    /** Owner only. fields: name, category, description, icon_url, opt_in_url, group_url, testers_needed, status (paused|active), test_instructions, test_login_hint. */
    suspend fun updateApp(appId: String, fields: Map<String, String?>): Result<Unit> = runCatching {
        guarded {
            postgrest.rpc("rpc_update_app", buildJsonObject {
                put("p_app_id", appId)
                put("p_fields", buildJsonObject { fields.forEach { (k, v) -> put(k, v) } })
            })
            Unit
        }
    }

    /** Syncs on-device package install/launch verification to app_testers. */
    suspend fun reportInstallStatus(appId: String, installed: Boolean, opened: Boolean = false): Result<Unit> = runCatching {
        guarded {
            postgrest.rpc("rpc_report_install_status", buildJsonObject {
                put("p_app_id", appId)
                put("p_installed", installed)
                put("p_opened", opened)
            })
            Unit
        }
    }
}

class ProgressRepository {
    suspend fun getAppProgress(appId: String): Result<AppProgressResponseDto> = runCatching {
        guarded {
            postgrest.rpc("rpc_get_app_progress", buildJsonObject { put("p_app_id", appId) })
                .decodeAs<AppProgressResponseDto>()
        }
    }

    suspend fun getTesterEmails(appId: String): Result<List<TesterEmailDto>> = runCatching {
        guarded {
            postgrest.rpc("rpc_get_tester_emails", buildJsonObject { put("p_app_id", appId) })
                .decodeAs<List<TesterEmailDto>>()
        }
    }

    suspend fun nudgeTester(appId: String, testerId: String): Result<Unit> = runCatching {
        guarded {
            postgrest.rpc("rpc_nudge_tester", buildJsonObject {
                put("p_app_id", appId)
                put("p_tester_id", testerId)
            })
            Unit
        }
    }

    suspend fun decideRejoin(appId: String, testerId: String, approve: Boolean): Result<Unit> = runCatching {
        guarded {
            postgrest.rpc("rpc_decide_rejoin", buildJsonObject {
                put("p_app_id", appId)
                put("p_tester_id", testerId)
                put("p_approve", approve)
            })
            Unit
        }
    }

    suspend fun removeTester(appId: String, testerId: String): Result<Unit> = runCatching {
        guarded {
            postgrest.rpc("rpc_remove_tester", buildJsonObject {
                put("p_app_id", appId)
                put("p_tester_id", testerId)
            })
            Unit
        }
    }
}

class ProfileRepository {
    suspend fun getProfile(userId: String? = null): Result<ProfileResponseDto> = runCatching {
        guarded {
            postgrest.rpc("rpc_get_profile", buildJsonObject { put("p_user_id", userId) })
                .decodeAs<ProfileResponseDto>()
        }
    }

    /** Only the values you pass (not null) are changed. Username is lower-cased by the server. */
    suspend fun updateProfile(
        username: String? = null,
        displayName: String? = null,
        bio: String? = null,
        avatarUrl: String? = null,
        isPublic: Boolean? = null,
        showHistory: Boolean? = null,
        findByEmail: Boolean? = null,
        playEmail: String? = null,
        deviceModel: String? = null,
        androidVersion: String? = null,
        theme: String? = null,
        language: String? = null
    ): Result<ProfileResponseDto> = runCatching {
        guarded {
            postgrest.rpc("rpc_update_profile", buildJsonObject {
                put("p_fields", buildJsonObject {
                    username?.let { put("username", it) }
                    displayName?.let { put("display_name", it) }
                    bio?.let { put("bio", it) }
                    avatarUrl?.let { put("avatar_url", it) }
                    isPublic?.let { put("is_public", it) }
                    showHistory?.let { put("show_history", it) }
                    findByEmail?.let { put("find_by_email", it) }
                    playEmail?.let { put("play_email", it) }
                    deviceModel?.let { put("device_model", it) }
                    androidVersion?.let { put("android_version", it) }
                    theme?.let { put("theme", it) }
                    language?.let { put("language", it) }
                })
            }).decodeAs<ProfileResponseDto>()
        }
    }
}

class InboxRepository {
    suspend fun listNotifications(limit: Int = 30, before: String? = null): Result<List<NotificationDto>> = runCatching {
        guarded {
            postgrest.rpc("rpc_list_notifications", buildJsonObject {
                put("p_limit", limit)
                put("p_before", before)
            }).decodeAs<List<NotificationDto>>()
        }
    }

    /** ids = null marks everything read. */
    suspend fun markRead(ids: List<String>? = null): Result<Unit> = runCatching {
        guarded {
            postgrest.rpc("rpc_mark_notifications_read", buildJsonObject {
                if (ids != null) put("p_ids", JsonArray(ids.map { JsonPrimitive(it) }))
            })
            Unit
        }
    }
}

class SettingsRepository {
    suspend fun savePrefs(prefs: Map<String, Any>): Result<NotificationPrefsDto> = runCatching {
        guarded {
            postgrest.rpc("rpc_save_prefs", buildJsonObject {
                put("p_prefs", buildJsonObject {
                    prefs.forEach { (k, v) ->
                        when (v) {
                            is Boolean -> put(k, v)
                            else -> put(k, v.toString())   // remind_at as "HH:mm"
                        }
                    }
                })
            }).decodeAs<NotificationPrefsDto>()
        }
    }

    suspend fun blockUser(userId: String): Result<Unit> = runCatching {
        guarded { postgrest.rpc("rpc_block_user", buildJsonObject { put("p_user_id", userId) }); Unit }
    }

    /** targetType: user | app | feedback */
    suspend fun report(targetType: String, targetId: String, reason: String): Result<Unit> = runCatching {
        guarded {
            postgrest.rpc("rpc_report", buildJsonObject {
                put("p_target_type", targetType)
                put("p_target_id", targetId)
                put("p_reason", reason)
            })
            Unit
        }
    }

    /** kind: bug | suggestion | praise. screenshotPath = "<uid>/<appId>/<file>" inside the feedback bucket. */
    suspend fun sendFeedback(appId: String, kind: String, body: String, screenshotPath: String? = null): Result<Unit> = runCatching {
        guarded {
            postgrest.rpc("rpc_send_feedback", buildJsonObject {
                put("p_app_id", appId)
                put("p_kind", kind)
                put("p_body", body)
                put("p_screenshot_path", screenshotPath)
            })
            Unit
        }
    }
}

class LeaderboardRepository {
    suspend fun getLeaderboard(
        filter: String = "all",
        limit: Int = 25,
        offset: Int = 0
    ): Result<LeaderboardResponseDto> = runCatching {
        guarded {
            postgrest.rpc("rpc_get_leaderboard", buildJsonObject {
                put("p_filter", filter)
                put("p_limit", limit)
                put("p_offset", offset)
            }).decodeAs<LeaderboardResponseDto>()
        }
    }
}

class CommunityRepository {
    fun fallbackConfig(joined: Boolean = false): CommunityGroupConfigDto = CommunityGroupConfigDto(
        groupName = AppConfig.COMMUNITY_GROUP_NAME,
        groupUrl = AppConfig.COMMUNITY_GROUP_URL,
        groupEmail = AppConfig.COMMUNITY_GROUP_EMAIL,
        joinedCommunityGroup = joined
    )

    suspend fun getConfig(): Result<CommunityGroupConfigDto> = runCatching {
        guarded { postgrest.rpc("rpc_get_community_config").decodeAs<CommunityGroupConfigDto>() }
    }

    suspend fun setGroupJoined(joined: Boolean = true): Result<CommunityGroupConfigDto> = runCatching {
        guarded {
            postgrest.rpc("rpc_set_community_group_joined", buildJsonObject {
                put("p_joined", joined)
            }).decodeAs<CommunityGroupConfigDto>()
        }
    }
}

class PresenceRepository {
    companion object {
        @Volatile
        private var lastPingAtMs: Long = 0L
        private const val MIN_PING_INTERVAL_MS = 60_000L
    }

    suspend fun ping(force: Boolean = false): Result<Unit> = runCatching {
        val now = System.currentTimeMillis()
        if (!force && (now - lastPingAtMs) < MIN_PING_INTERVAL_MS) return@runCatching
        lastPingAtMs = now
        guarded {
            postgrest.rpc("rpc_ping_presence")
            Unit
        }
    }
}

class SwapRepository {
    suspend fun getSwapHub(
        query: String? = null,
        limit: Int = 20,
        offset: Int = 0
    ): Result<SwapHubResponseDto> = runCatching {
        guarded {
            postgrest.rpc("rpc_get_swap_hub", buildJsonObject {
                put("p_q", query)
                put("p_limit", limit)
                put("p_offset", offset)
            }).decodeAs<SwapHubResponseDto>()
        }
    }

    suspend fun requestSwap(
        requesterAppId: String,
        targetAppId: String,
        note: String? = null
    ): Result<Unit> = runCatching {
        guarded {
            postgrest.rpc("rpc_request_swap", buildJsonObject {
                put("p_requester_app_id", requesterAppId)
                put("p_target_app_id", targetAppId)
                put("p_note", note)
            })
            Unit
        }
    }

    suspend fun respondSwap(swapId: String, action: String): Result<Unit> = runCatching {
        guarded {
            postgrest.rpc("rpc_respond_swap", buildJsonObject {
                put("p_swap_id", swapId)
                put("p_action", action)
            })
            Unit
        }
    }
}

