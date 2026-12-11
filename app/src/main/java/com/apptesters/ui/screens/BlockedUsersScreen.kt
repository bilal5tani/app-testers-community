package com.apptesters.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.apptesters.data.SupabaseClientProvider
import com.apptesters.domain.AppError
import com.apptesters.domain.userMessage
import com.apptesters.ui.components.*
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class BlockedUserDto(
    @SerialName("user_id") val userId: String,
    @SerialName("display_name") val displayName: String = "",
    val username: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null
)

private object BlocksRepository {
    private val postgrest get() = SupabaseClientProvider.client.postgrest

    private inline fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw AppError.fromMessage(e.message)
    }

    suspend fun list(): Result<List<BlockedUserDto>> = runCatching {
        guarded { postgrest.rpc("rpc_list_blocks").decodeAs<List<BlockedUserDto>>() }
    }

    suspend fun unblock(userId: String): Result<Unit> = runCatching {
        guarded { postgrest.rpc("rpc_unblock_user", buildJsonObject { put("p_user_id", userId) }); Unit }
    }
}

@Composable
fun BlockedUsersScreen(onBack: () -> Unit = {}) {
    val c = Atc.colors
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var list by remember { mutableStateOf<List<BlockedUserDto>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        val r = BlocksRepository.list()
        r.onSuccess { list = it; error = null }
        r.onFailure { error = it.userMessage() }
        loading = false
    }
    LaunchedEffect(Unit) { load() }

    Box(Modifier.fillMaxSize().background(c.bg).navigationBarsPadding()) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            AtcTopBar(onBack = onBack, title = "Blocked users")
            when {
                loading -> LoadingBox(Modifier.weight(1f))
                error != null -> ErrorBox(error!!, onRetry = { loading = true; scope.launch { load() } }, modifier = Modifier.weight(1f))
                else -> Column(
                    Modifier.weight(1f).fillMaxWidth().widthIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Text("Blocked people cannot see your apps and you cannot see theirs. Unblock to make them visible again.", color = c.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(horizontal = 4.dp))
                    if (list.isEmpty()) {
                        EmptyBox(
                            text = "You have not blocked anyone.",
                            title = "No blocked users",
                            icon = AtcIcons.ShieldCheck,
                            modifier = Modifier.fillMaxWidth().padding(top = 48.dp)
                        )
                    } else AtcCard {
                        list.forEachIndexed { i, u ->
                            if (i > 0) HorizontalDivider(color = c.divider)
                            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(44.dp).clip(CircleShape).background(tintFor(u.displayName)), contentAlignment = Alignment.Center) {
                                    if (!u.avatarUrl.isNullOrBlank()) AsyncImage(u.avatarUrl, u.displayName, Modifier.fillMaxSize())
                                    else Text(u.displayName.trim().take(2).uppercase(), color = Color(0xFF121212), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(u.displayName.ifBlank { "User" }, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                                    if (!u.username.isNullOrBlank()) Text("@${u.username}", color = c.muted, fontSize = 13.sp, maxLines = 1)
                                }
                                PillButton("Unblock", {
                                    scope.launch {
                                        busyId = u.userId
                                        val r = BlocksRepository.unblock(u.userId)
                                        busyId = null
                                        if (r.isSuccess) { snackbar.showSnackbar("Unblocked ${u.displayName}."); load() }
                                        else snackbar.showSnackbar(r.exceptionOrNull()?.userMessage() ?: "Failed.")
                                    }
                                }, height = 44.dp, outlined = true, content = c.ink, enabled = busyId == null)
                            }
                        }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}
