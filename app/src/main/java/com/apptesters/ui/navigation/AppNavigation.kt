package com.apptesters.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.activity.compose.BackHandler
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.apptesters.data.AuthRepository
import com.apptesters.data.NetworkMonitor
import com.apptesters.data.RealtimeFeeds
import com.apptesters.data.SupabaseClientProvider
import com.apptesters.data.dto.NotificationDto
import com.apptesters.data.repository.AppsRepository
import com.apptesters.data.repository.CommunityRepository
import com.apptesters.data.repository.PreferencesRepository
import com.apptesters.data.repository.ProfileRepository
import com.apptesters.domain.userMessage
import com.apptesters.push.DeepLink
import com.apptesters.push.PushSetup
import com.apptesters.ui.components.*
import com.apptesters.ui.screens.*
import com.apptesters.ui.theme.Atc
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

enum class AppDestination(val title: String) {
    HOME("Home"),
    DISCOVER("Discover"),
    SWAP("Swap"),
    ADD_APP("Add"),
    NOTIFICATIONS("Inbox"),
    PROFILE("Profile")
}

sealed interface SubScreen {
    data class AppDetail(val appId: String) : SubScreen
    data class LiveProgress(val appId: String) : SubScreen
    data object Leaderboard : SubScreen
    data class SwapHub(val targetAppId: String? = null) : SubScreen
    data class NotificationDetail(val notification: NotificationDto) : SubScreen
    data class UserProfile(val userId: String) : SubScreen
    data object Settings : SubScreen
    data object EditProfile : SubScreen
    data object NotificationSettings : SubScreen
    data object Appearance : SubScreen
    data object PrivacyAccount : SubScreen
    data object BlockedUsers : SubScreen
}

/** Top level: signed out -> Onboarding, signed in -> profile check -> main app. */
@Composable
fun AppRoot() {
    val status by SupabaseClientProvider.client.auth.sessionStatus.collectAsState()
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (status) {
            is SessionStatus.Initializing -> CenteredLoader()
            is SessionStatus.Authenticated -> ProfileGate()
            else -> OnboardingScreen()
        }
    }
}

private sealed interface GateState {
    data object Loading : GateState
    data object NeedsSetup : GateState
    data object NeedsCommunityGroup : GateState
    data object Ready : GateState
    data class Failed(val message: String) : GateState
}

@Composable
private fun ProfileGate() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { PreferencesRepository(context.applicationContext) }
    var state by remember { mutableStateOf<GateState>(GateState.Loading) }
    var attempt by remember { mutableIntStateOf(0) }

    suspend fun resolvePostProfileGate(): GateState {
        val localJoined = prefs.communityGroupJoinedFlow.first()
        val promptSeen = prefs.communityGroupPromptSeenFlow.first()
        val remoteJoined = CommunityRepository().getConfig().getOrNull()?.joinedCommunityGroup == true
        if (remoteJoined && !localJoined) {
            prefs.setCommunityGroupJoined(true)
        }
        return if (localJoined || remoteJoined || promptSeen) {
            GateState.Ready
        } else {
            GateState.NeedsCommunityGroup
        }
    }

    LaunchedEffect(attempt) {
        state = GateState.Loading
        val result = ProfileRepository().getProfile()
        state = if (result.isSuccess) {
            val profile = result.getOrNull()
            DiscoverBadge.setMyAppIds(profile?.myApps?.map { it.id }?.toSet() ?: emptySet())
            val username = profile?.profile?.username
            if (username.isNullOrBlank()) GateState.NeedsSetup else resolvePostProfileGate()
        } else {
            GateState.Failed(result.exceptionOrNull()?.userMessage() ?: "Something went wrong.")
        }
    }

    when (val s = state) {
        GateState.Loading -> CenteredLoader()
        GateState.NeedsSetup -> EditProfileScreen(
            firstRun = true,
            onSaved = {
                scope.launch {
                    state = resolvePostProfileGate()
                }
            }
        )
        GateState.NeedsCommunityGroup -> CommunityGroupSetupScreen(
            onFinished = { state = GateState.Ready }
        )
        GateState.Ready -> MainAppNavigation()
        is GateState.Failed -> Column(
            modifier = Modifier.fillMaxSize().background(Atc.colors.bg).statusBarsPadding().navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ErrorBox(
                message = s.message,
                onRetry = { attempt++ },
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = { scope.launch { AuthRepository(context).signOut() } },
                modifier = Modifier.padding(bottom = 24.dp)
            ) {
                Text("Sign out", color = Atc.colors.muted, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun CenteredLoader() {
    Box(modifier = Modifier.fillMaxSize().background(Atc.colors.bg), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = if (Atc.colors.isDark) Atc.colors.accent else Atc.colors.ink)
    }
}

@Composable
fun MainAppNavigation() {
    var currentDestination by remember { mutableStateOf(AppDestination.HOME) }
    val backStack = remember { mutableStateListOf<SubScreen>() }
    var hasPendingSwaps by remember { mutableStateOf(false) }

    fun pushSub(screen: SubScreen) {
        backStack.add(screen)
    }

    fun popSub() {
        if (backStack.isNotEmpty()) {
            backStack.removeAt(backStack.lastIndex)
        }
    }

    fun clearSubsAndGo(dest: AppDestination) {
        backStack.clear()
        currentDestination = dest
    }

    PushSetup()

    val navContext = LocalContext.current
    val prefs = remember { PreferencesRepository(navContext.applicationContext) }
    val seenAppIds by prefs.seenAppIdsFlow.collectAsState(initial = emptySet())
    var discoverBaselineMs by remember { mutableStateOf<Long?>(null) }
    val discoverHasNew by DiscoverBadge.hasNew.collectAsState()

    LaunchedEffect(Unit) {
        val baseline = prefs.getOrCreateDiscoverBaseline()
        discoverBaselineMs = baseline
        DiscoverBadge.updateContext(baseline, seenAppIds)
        AppsRepository().discover(limit = 20, offset = 0).onSuccess { list ->
            DiscoverBadge.updateApps(list)
        }
    }

    LaunchedEffect(discoverBaselineMs, seenAppIds) {
        val base = discoverBaselineMs ?: return@LaunchedEffect
        DiscoverBadge.updateContext(base, seenAppIds)
    }

    val latestDestination by rememberUpdatedState(currentDestination)
    LaunchedEffect(Unit) {
        runCatching {
            RealtimeFeeds.discoverChanges().collect {
                if (latestDestination != AppDestination.DISCOVER) {
                    delay(1_500)
                    AppsRepository().discover(limit = 20, offset = 0).onSuccess { list ->
                        DiscoverBadge.updateApps(list)
                    }
                }
            }
        }
    }

    var online by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        NetworkMonitor.isOnline(navContext).collect { now ->
            online = now
        }
    }

    // Tap on a push notification: jump to the app, its live progress, home, discover, swaps, or inbox.
    val deepLink by DeepLink.pending.collectAsState()
    LaunchedEffect(deepLink) {
        val r = deepLink ?: return@LaunchedEffect
        val parts = r.split("/")
        when {
            parts.size >= 3 && parts[0] == "app" && parts[2] == "progress" -> {
                backStack.clear()
                pushSub(SubScreen.LiveProgress(parts[1]))
            }
            parts.size >= 2 && parts[0] == "app" -> {
                backStack.clear()
                pushSub(SubScreen.AppDetail(parts[1]))
            }
            r == "swaps" -> clearSubsAndGo(AppDestination.SWAP)
            r == "discover" -> clearSubsAndGo(AppDestination.DISCOVER)
            r == "home" -> clearSubsAndGo(AppDestination.HOME)
            else -> clearSubsAndGo(AppDestination.NOTIFICATIONS)
        }
        DeepLink.consume()
    }

    // Phone back button / gesture: step back one level; only the Home tab lets the app close.
    BackHandler(enabled = backStack.isNotEmpty() || currentDestination != AppDestination.HOME) {
        if (backStack.isNotEmpty()) {
            popSub()
        } else {
            currentDestination = AppDestination.HOME
        }
    }

    Box(Modifier.fillMaxSize()) {
        Surface(modifier = Modifier.fillMaxSize(), color = Atc.colors.bg) {
            when (val screen = backStack.lastOrNull()) {
                is SubScreen.AppDetail -> {
                    AppDetailScreen(
                        appId = screen.appId,
                        onBack = { popSub() },
                        onNavigateToLiveProgress = { id -> pushSub(SubScreen.LiveProgress(id)) },
                        onNavigateToSwap = { id -> pushSub(SubScreen.SwapHub(targetAppId = id)) }
                    )
                }
                is SubScreen.LiveProgress -> {
                    LiveProgressScreen(
                        appId = screen.appId,
                        onBack = { popSub() },
                        onOpenProfile = { id -> pushSub(SubScreen.UserProfile(id)) }
                    )
                }
                is SubScreen.Leaderboard -> {
                    LeaderboardScreen(
                        onBack = { popSub() },
                        onOpenProfile = { id -> pushSub(SubScreen.UserProfile(id)) },
                        onOpenApp = { id -> pushSub(SubScreen.AppDetail(id)) }
                    )
                }
                is SubScreen.SwapHub -> {
                    SwapHubScreen(
                        initialTargetAppId = screen.targetAppId,
                        onBack = { popSub() },
                        onOpenApp = { id -> pushSub(SubScreen.AppDetail(id)) },
                        onOpenProfile = { id -> pushSub(SubScreen.UserProfile(id)) },
                        onNavigateToAddApp = { clearSubsAndGo(AppDestination.ADD_APP) },
                        onPendingSwapsChanged = { hasPendingSwaps = it > 0 }
                    )
                }
                is SubScreen.NotificationDetail -> {
                    NotificationDetailScreen(
                        notification = screen.notification,
                        onBack = { popSub() },
                        onOpenApp = { id -> pushSub(SubScreen.AppDetail(id)) },
                        onOpenProfile = { id -> pushSub(SubScreen.UserProfile(id)) },
                        onOpenSwaps = { clearSubsAndGo(AppDestination.SWAP) }
                    )
                }
                is SubScreen.UserProfile -> {
                    UserProfileScreen(
                        userId = screen.userId,
                        onBack = { popSub() },
                        onOpenApp = { id -> pushSub(SubScreen.AppDetail(id)) }
                    )
                }
                is SubScreen.Settings -> {
                    SettingsScreen(
                        onNavigateToEditProfile = { pushSub(SubScreen.EditProfile) },
                        onNavigateToNotificationSettings = { pushSub(SubScreen.NotificationSettings) },
                        onNavigateToAppearance = { pushSub(SubScreen.Appearance) },
                        onNavigateToPrivacy = { pushSub(SubScreen.PrivacyAccount) },
                        onNavigateToBlocked = { pushSub(SubScreen.BlockedUsers) },
                        onBack = { popSub() }
                    )
                }
                is SubScreen.EditProfile -> {
                    EditProfileScreen(
                        onBack = { popSub() },
                        onSaved = { popSub() }
                    )
                }
                is SubScreen.NotificationSettings -> {
                    NotificationSettingsScreen(onBack = { popSub() })
                }
                is SubScreen.Appearance -> {
                    AppearanceScreen(onBack = { popSub() })
                }
                is SubScreen.BlockedUsers -> {
                    BlockedUsersScreen(onBack = { popSub() })
                }
                is SubScreen.PrivacyAccount -> {
                    PrivacyAccountScreen(
                        onBack = { popSub() },
                        onSignedOut = { /* AppRoot switches to Onboarding by itself */ }
                    )
                }
                null -> {
                    val tabs = listOf(
                        AppDestination.HOME to NavItem("Home", AtcIcons.Home),
                        AppDestination.DISCOVER to NavItem(
                            "Discover",
                            AtcIcons.Compass,
                            badge = discoverHasNew,
                            badgeColor = Atc.colors.danger
                        ),
                        AppDestination.SWAP to NavItem("Swap", AtcIcons.Swap, badge = hasPendingSwaps),
                        AppDestination.ADD_APP to NavItem("Add", AtcIcons.Plus),
                        AppDestination.PROFILE to NavItem("Profile", AtcIcons.Person),
                    )
                    Scaffold(
                        containerColor = Atc.colors.bg,
                        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                        bottomBar = {
                            AtcBottomBar(
                                items = tabs.map { it.second },
                                selectedIndex = tabs.indexOfFirst { it.first == currentDestination },
                                onSelect = { currentDestination = tabs[it].first }
                            )
                        }
                    ) { innerPadding ->
                        Box(modifier = Modifier.padding(innerPadding)) {
                            when (currentDestination) {
                                AppDestination.HOME -> HomeScreen(
                                    onNavigateToDiscover = { currentDestination = AppDestination.DISCOVER },
                                    onNavigateToAppDetail = { appId -> pushSub(SubScreen.AppDetail(appId)) },
                                    onNavigateToLiveProgress = { appId -> pushSub(SubScreen.LiveProgress(appId)) },
                                    onNavigateToInbox = { currentDestination = AppDestination.NOTIFICATIONS },
                                    onNavigateToAddApp = { currentDestination = AppDestination.ADD_APP },
                                    onNavigateToLeaderboard = { pushSub(SubScreen.Leaderboard) },
                                    onNavigateToSwapHub = { currentDestination = AppDestination.SWAP },
                                    onPendingSwapsChanged = { hasPendingSwaps = it > 0 }
                                )
                                AppDestination.DISCOVER -> DiscoverScreen(
                                    onNavigateToAppDetail = { appId -> pushSub(SubScreen.AppDetail(appId)) },
                                    onNavigateToLeaderboard = { pushSub(SubScreen.Leaderboard) },
                                    onNavigateToUserProfile = { userId -> pushSub(SubScreen.UserProfile(userId)) }
                                )
                                AppDestination.SWAP -> SwapHubScreen(
                                    onBack = null,
                                    onOpenApp = { appId -> pushSub(SubScreen.AppDetail(appId)) },
                                    onOpenProfile = { userId -> pushSub(SubScreen.UserProfile(userId)) },
                                    onNavigateToAddApp = { currentDestination = AppDestination.ADD_APP },
                                    onPendingSwapsChanged = { hasPendingSwaps = it > 0 }
                                )
                                AppDestination.ADD_APP -> AddAppScreen(
                                    onAppCreated = { currentDestination = AppDestination.HOME },
                                    onNavigateToDiscover = { currentDestination = AppDestination.DISCOVER }
                                )
                                AppDestination.NOTIFICATIONS -> {
                                    NotificationsScreen(
                                        onOpenNotification = { n -> pushSub(SubScreen.NotificationDetail(n)) },
                                        onBack = { currentDestination = AppDestination.HOME }
                                    )
                                }
                                AppDestination.PROFILE -> ProfileScreen(
                                    onNavigateToSettings = { pushSub(SubScreen.Settings) },
                                    onNavigateToEditProfile = { pushSub(SubScreen.EditProfile) },
                                    onNavigateToAppDetail = { appId -> pushSub(SubScreen.AppDetail(appId)) },
                                    onNavigateToLeaderboard = { pushSub(SubScreen.Leaderboard) }
                                )
                            }
                        }
                    }
                }
            }
        }
        if (!online) {
            Box(
                Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 6.dp)
                    .clip(CircleShape).background(Color(0xFF121212)).padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text("No internet connection", color = Color(0xFFF3F1EA), fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}
