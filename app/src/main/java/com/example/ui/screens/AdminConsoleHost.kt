package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MonetizationOn
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.LocalPrefsRepository
import com.example.data.model.CompliancePage
import com.example.data.model.DailyAnalyticsDoc
import com.example.data.model.NewsArticle
import com.example.data.model.SiteConfigDoc
import com.example.data.model.StoryStatDoc
import com.example.data.model.UiState
import com.example.data.remote.AdminAnalyticsRepository
import com.example.data.remote.FirestoreProvider
import com.example.ui.auth.signOut
import com.example.ui.theme.EmblemBgEdge
import com.example.ui.utils.openExternalUrl
import com.example.ui.utils.sendContactEmail
import com.example.ui.utils.shareToWhatsApp
import com.example.ui.viewmodel.AdminViewModel
import com.example.ui.viewmodel.AppUpdateUiState
import com.example.ui.viewmodel.AppUpdateViewModel
import com.example.ui.viewmodel.NewsViewModel

private enum class AdminTab(val label: String, val icon: ImageVector) {
    OVERVIEW("Overview", Icons.Rounded.Dashboard),
    NEWSROOM("Newsroom", Icons.Rounded.Newspaper),
    ADSENSE("AdSense", Icons.Rounded.MonetizationOn),
    ACCOUNT("Account", Icons.Rounded.Security)
}

@Composable
fun AdminConsoleHost(
    currentUserId: String,
    userEmail: String,
    newsViewModel: NewsViewModel,
    appUpdateViewModel: AppUpdateViewModel,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    modifier: Modifier = Modifier
) {
    val adminViewModel: AdminViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val db = FirestoreProvider.getDatabase(app)
                AdminViewModel(
                    adminRepo = AdminAnalyticsRepository(db),
                    prefsRepo = LocalPrefsRepository(app),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val snackbarHostState = remember { SnackbarHostState() }

    val isAdmin by adminViewModel.isAdminVerified.collectAsStateWithLifecycle()
    val adsState by adminViewModel.adsConfigState.collectAsStateWithLifecycle()
    val dailyState by adminViewModel.dailyAnalyticsState.collectAsStateWithLifecycle()
    val topStoriesState by adminViewModel.topStoriesState.collectAsStateWithLifecycle()
    val localAnalytics by adminViewModel.localAnalytics.collectAsStateWithLifecycle()
    val statusMessage by adminViewModel.statusMessage.collectAsStateWithLifecycle()
    val cloudStatusNotice by adminViewModel.cloudStatusNotice.collectAsStateWithLifecycle()
    val isSaving by adminViewModel.isSaving.collectAsStateWithLifecycle()

    val selectedCategory by newsViewModel.selectedCategory.collectAsStateWithLifecycle()
    val articlesByCategory by newsViewModel.articlesByCategory.collectAsStateWithLifecycle()
    val isRefreshing by newsViewModel.isRefreshing.collectAsStateWithLifecycle()
    val bookmarks by newsViewModel.bookmarks.collectAsStateWithLifecycle()

    val updateUiState by appUpdateViewModel.uiState.collectAsStateWithLifecycle()
    val updateSourceUrl by appUpdateViewModel.updateSourceUrl.collectAsStateWithLifecycle()
    val updateSummary by appUpdateViewModel.lastCheckSummary.collectAsStateWithLifecycle()

    var activeTab by remember { mutableStateOf(AdminTab.OVERVIEW) }
    var activeArticle by remember { mutableStateOf<NewsArticle?>(null) }
    var activeCompliance by remember { mutableStateOf<CompliancePage?>(null) }
    var showEditMetrics by remember { mutableStateOf(false) }

    LaunchedEffect(statusMessage) {
        val msg = statusMessage ?: return@LaunchedEffect
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        snackbarHostState.showSnackbar(
            message = msg,
            duration = SnackbarDuration.Long
        )
        adminViewModel.clearStatusMessage()
    }

    val bookmarkKeys = remember(bookmarks) { bookmarks.map { it.storyKey }.toSet() }
    val logoPreview = if (LocalInspectionMode.current) {
        painterResource(R.drawable.ic_quicknews_logo)
    } else null

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = EmblemBgEdge,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(40.dp)
                            ) {
                                AsyncImage(
                                    model = R.drawable.ic_quicknews_logo,
                                    contentDescription = "QuickNews IN logo",
                                    placeholder = logoPreview,
                                    error = logoPreview,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(4.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "QuickNews IN",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Admin • $OWNER_ADMIN_ID",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = activeTab.label.uppercase(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
        bottomBar = {
            if (isAdmin == true) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    AdminTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = tab == activeTab,
                            onClick = { activeTab = tab },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                            modifier = Modifier.testTag("admin_tab_${tab.name.lowercase()}")
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (isAdmin) {
                null -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                false -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(28.dp)
                            .testTag("unauthorized_admin_screen"),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(56.dp)
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "Owner Access Only",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(8.dp))
                        val cleanEmail = userEmail.trim()
                        val matchesOwnerEmail = cleanEmail.equals(
                            AdminAnalyticsRepository.ADMIN_EMAIL.trim(),
                            ignoreCase = true
                        )
                        Text(
                            text = if (matchesOwnerEmail) {
                                "Signed in as $cleanEmail, but Google did not return a verified email claim or Firestore denied admin access. Verify your Google account email and try signing in again."
                            } else {
                                "Signed in as ${cleanEmail.ifBlank { "unknown account" }}. This private console is restricted exclusively to ${AdminAnalyticsRepository.ADMIN_EMAIL} ($OWNER_NAME)."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(22.dp))
                        Button(
                            onClick = { signOut(credentialManager, scope) },
                            modifier = Modifier.height(50.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Sign out & switch account")
                        }
                    }
                }

                true -> {
                    val cloudDaily = (dailyState as? UiState.Success<DailyAnalyticsDoc?>)?.data
                    val cloudStories = (topStoriesState as? UiState.Success<List<StoryStatDoc>>)?.data.orEmpty()
                    val cloudAds = (adsState as? UiState.Success<SiteConfigDoc?>)?.data

                    when (activeTab) {
                        AdminTab.OVERVIEW -> AdminOverviewTab(
                            cloudDaily = cloudDaily,
                            cloudStories = cloudStories,
                            localAnalytics = localAnalytics,
                            isSaving = isSaving,
                            cloudStatusNotice = cloudStatusNotice,
                            onReconnectCloud = adminViewModel::reconnectCloud,
                            onSyncNow = { adminViewModel.syncLocalStats(localAnalytics) },
                            onEditMetricsClick = { showEditMetrics = true },
                            onOpenNewsroom = { activeTab = AdminTab.NEWSROOM }
                        )

                        AdminTab.NEWSROOM -> AdminNewsroomTab(
                            selectedCategory = selectedCategory,
                            feedState = articlesByCategory[selectedCategory] ?: UiState.Loading,
                            isRefreshing = isRefreshing,
                            bookmarkKeys = bookmarkKeys,
                            onSelectCategory = newsViewModel::selectCategory,
                            onRefresh = newsViewModel::refreshCurrentCategory,
                            onReadArticle = { article ->
                                adminViewModel.recordStoryEvent(article, isShare = false)
                                activeArticle = article
                            },
                            onShareArticle = { article ->
                                adminViewModel.recordStoryEvent(article, isShare = true)
                                shareToWhatsApp(context, article)
                            },
                            onToggleBookmark = newsViewModel::toggleBookmark
                        )

                        AdminTab.ADSENSE -> AdminAdSenseTab(
                            cloudAds = cloudAds,
                            isSaving = isSaving,
                            onSaveAds = { enabled, clientId ->
                                adminViewModel.saveAdsConfig(enabled, clientId) { e, id ->
                                    newsViewModel.updateCachedAdsConfig(e, id)
                                }
                            }
                        )

                        AdminTab.ACCOUNT -> AdminAccountTab(
                            userEmail = userEmail,
                            isDarkTheme = isDarkTheme,
                            onToggleTheme = onToggleTheme,
                            onOpenGoogleSecurity = { openExternalUrl(context, GOOGLE_SECURITY_URL) },
                            onOpenGoogleRecovery = { openExternalUrl(context, GOOGLE_RECOVERY_URL) },
                            onOpenCompliance = { page -> activeCompliance = page },
                            updateUiState = updateUiState,
                            updateSourceUrl = updateSourceUrl,
                            updateSummary = updateSummary,
                            onCheckForUpdates = {
                                if (updateUiState is AppUpdateUiState.UpdateAvailable ||
                                    updateUiState is AppUpdateUiState.ReadyToInstall
                                ) {
                                    appUpdateViewModel.reopenUpdateDialog()
                                } else {
                                    appUpdateViewModel.checkForUpdates(isManual = true)
                                }
                            },
                            onConfigureUpdateSource = appUpdateViewModel::openSourceConfigDialog,
                            onSignOut = { signOut(credentialManager, scope) }
                        )
                    }

                    if (showEditMetrics) {
                        EditDailyMetricsSheet(
                            initialTotal = maxOf(cloudDaily?.totalViews ?: 0L, localAnalytics.totalViews),
                            initialVisits = maxOf(cloudDaily?.todayVisits ?: 0L, localAnalytics.todayVisits),
                            initialTop = maxOf(cloudDaily?.topNewsViews ?: 0L, localAnalytics.topNewsViews),
                            initialWb = maxOf(cloudDaily?.wbViews ?: 0L, localAnalytics.wbViews),
                            initialJobs = maxOf(cloudDaily?.jobsViews ?: 0L, localAnalytics.jobsViews),
                            initialIndia = maxOf(cloudDaily?.indiaViews ?: 0L, localAnalytics.indiaViews),
                            initialGlobal = maxOf(cloudDaily?.globalViews ?: 0L, localAnalytics.globalViews),
                            onDismiss = { showEditMetrics = false },
                            onSave = { total, visits, top, wb, jobs, india, global ->
                                adminViewModel.saveManualDailyMetrics(
                                    totalViews = total,
                                    todayVisits = visits,
                                    topNewsViews = top,
                                    wbViews = wb,
                                    jobsViews = jobs,
                                    indiaViews = india,
                                    globalViews = global
                                )
                            }
                        )
                    }
                }
            }
        }
    }

    activeArticle?.let { article ->
        ArticleDetailSheet(
            article = article,
            isBookmarked = article.storyKey in bookmarkKeys,
            onDismiss = { activeArticle = null },
            onWhatsAppShare = {
                adminViewModel.recordStoryEvent(article, isShare = true)
                shareToWhatsApp(context, article)
            },
            onBookmarkToggle = { newsViewModel.toggleBookmark(article) },
            onOpenOriginal = {
                adminViewModel.recordStoryEvent(article, isShare = false)
                openExternalUrl(context, article.url)
            }
        )
    }

    activeCompliance?.let { page ->
        ComplianceModal(
            page = page,
            onDismiss = { activeCompliance = null },
            onContactEmailClick = { email ->
                sendContactEmail(context, email, "QuickNews IN Admin Inquiry")
            }
        )
    }
}
