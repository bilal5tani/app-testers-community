package com.apptesters.data

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Realtime "something changed" signals. Each emission means: reload the screen's data.
 * Uses filtered postgres_changes channels, unique channel topics to avoid remove/subscribe races,
 * and conflation so event bursts never hammer the database.
 */
object RealtimeFeeds {
    private val client get() = SupabaseClientProvider.client
    private val sharedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val sharedDiscoverFlow: Flow<Unit> = channelFlow {
        val ch = client.channel("discover_apps:${UUID.randomUUID()}")
        try {
            val apps = ch.postgresChangeFlow<PostgresAction>(schema = "public") {
                table = "apps"
            }
            ch.subscribe()
            launch { apps.collect { send(Unit) } }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Gracefully stay silent if realtime connection fails
        }
        awaitClose { sharedScope.launch { runCatching { client.realtime.removeChannel(ch) } } }
    }.conflate().shareIn(
        scope = sharedScope,
        started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 3_000L),
        replay = 0
    )

    /** Owner's Live Progress: check-ins, testers, rejoins, and install status of one app. */
    fun progressChanges(appId: String): Flow<Unit> = channelFlow {
        val ch = client.channel("progress:$appId:${UUID.randomUUID()}")
        try {
            val checkIns = ch.postgresChangeFlow<PostgresAction>(schema = "public") {
                table = "check_ins"
                filter("app_id", FilterOperator.EQ, appId)
            }
            val testers = ch.postgresChangeFlow<PostgresAction>(schema = "public") {
                table = "app_testers"
                filter("app_id", FilterOperator.EQ, appId)
            }
            val rejoins = ch.postgresChangeFlow<PostgresAction>(schema = "public") {
                table = "rejoin_requests"
                filter("app_id", FilterOperator.EQ, appId)
            }
            val statuses = ch.postgresChangeFlow<PostgresAction>(schema = "public") {
                table = "tester_status"
                filter("app_id", FilterOperator.EQ, appId)
            }
            ch.subscribe()
            launch { checkIns.collect { send(Unit) } }
            launch { testers.collect { send(Unit) } }
            launch { rejoins.collect { send(Unit) } }
            launch { statuses.collect { send(Unit) } }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        awaitClose { sharedScope.launch { runCatching { client.realtime.removeChannel(ch) } } }
    }.conflate()

    /** Inbox: new notification rows for the signed-in user. */
    fun inboxChanges(): Flow<Unit> = channelFlow {
        val userId = client.auth.currentUserOrNull()?.id ?: return@channelFlow
        val ch = client.channel("inbox:$userId:${UUID.randomUUID()}")
        try {
            val inserts = ch.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
                table = "notifications"
                filter("user_id", FilterOperator.EQ, userId)
            }
            ch.subscribe()
            launch { inserts.collect { send(Unit) } }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        awaitClose { sharedScope.launch { runCatching { client.realtime.removeChannel(ch) } } }
    }.conflate()

    /** Discover & Home: low-volume live listing status updates via a single shared channel. */
    fun discoverChanges(): Flow<Unit> = sharedDiscoverFlow

    /** Swap Test Hub: user-filtered updates on incoming/outgoing/active/completed swap requests. */
    fun swapChanges(): Flow<Unit> = channelFlow {
        val userId = client.auth.currentUserOrNull()?.id ?: return@channelFlow
        val chIn = client.channel("swaps_in:$userId:${UUID.randomUUID()}")
        val chOut = client.channel("swaps_out:$userId:${UUID.randomUUID()}")
        try {
            val incomingSwaps = chIn.postgresChangeFlow<PostgresAction>(schema = "public") {
                table = "swap_requests"
                filter("target_id", FilterOperator.EQ, userId)
            }
            val outgoingSwaps = chOut.postgresChangeFlow<PostgresAction>(schema = "public") {
                table = "swap_requests"
                filter("requester_id", FilterOperator.EQ, userId)
            }
            chIn.subscribe()
            chOut.subscribe()
            launch { incomingSwaps.collect { send(Unit) } }
            launch { outgoingSwaps.collect { send(Unit) } }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        awaitClose {
            sharedScope.launch {
                runCatching { client.realtime.removeChannel(chIn) }
                runCatching { client.realtime.removeChannel(chOut) }
            }
        }
    }.conflate()
}
