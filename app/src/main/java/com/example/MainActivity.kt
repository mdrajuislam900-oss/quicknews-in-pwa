package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.local.LocalPrefsRepository
import com.example.data.model.CompliancePage
import com.example.data.model.NewsArticle
import com.example.data.model.UiState
import com.example.data.remote.RssNewsRepository
import com.example.ui.components.QuickNewsMasthead
import com.example.ui.screens.AdminDashboardScreen
import com.example.ui.screens.ArticleDetailSheet
import com.example.ui.screens.BookmarksView
import com.example.ui.screens.ComplianceModal
import com.example.ui.screens.NewsFeedScreen
import com.example.ui.theme.QuickNewsTheme
import com.example.ui.utils.openExternalUrl
import com.example.ui.utils.requestPinHomeShortcut
import com.example.ui.utils.sendContactEmail
import com.example.ui.utils.shareToWhatsApp
import com.example.ui.viewmodel.NewsViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            QuickNewsAppRoot()
        }
    }
}

@Composable
fun QuickNewsAppRoot() {
    val newsViewModel: NewsViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                NewsViewModel(
                    prefsRepo = LocalPrefsRepository(app),
                    rssRepo = RssNewsRepository()
                )
            }
        }
    )

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val isDarkTheme by newsViewModel.isDarkTheme.collectAsStateWithLifecycle()
    val selectedCategory by newsViewModel.selectedCategory.collectAsStateWithLifecycle()
    val articlesByCategory by newsViewModel.articlesByCategory.collectAsStateWithLifecycle()
    val isRefreshing by newsViewModel.isRefreshing.collectAsStateWithLifecycle()
    val showingOfflineCache by newsViewModel.showingOfflineCache.collectAsStateWithLifecycle()
    val searchQuery by newsViewModel.searchQuery.collectAsStateWithLifecycle()
    val bookmarks by newsViewModel.bookmarks.collectAsStateWithLifecycle()
    val installBannerDismissed by newsViewModel.installBannerDismissed.collectAsStateWithLifecycle()
    val adsConfig by newsViewModel.adsConfig.collectAsStateWithLifecycle()
    val localAnalytics by newsViewModel.localAnalytics.collectAsStateWithLifecycle()
    val feedback by newsViewModel.feedback.collectAsStateWithLifecycle()

    var showingBookmarks by remember { mutableStateOf(false) }
    var searchVisible by remember { mutableStateOf(false) }
    var activeArticle by remember { mutableStateOf<NewsArticle?>(null) }
    var activeCompliancePage by remember { mutableStateOf<CompliancePage?>(null) }
    var showingAdminDashboard by remember { mutableStateOf(false) }

    // Secret 5-tap admin unlock tracker
    var tapCount by remember { mutableIntStateOf(0) }
    var lastTapMillis by remember { mutableLongStateOf(0L) }

    val onSecretAdminTap: () -> Unit = {
        val now = System.currentTimeMillis()
        if (now - lastTapMillis > 1_800L) {
            tapCount = 1
        } else {
            tapCount += 1
        }
        lastTapMillis = now
        if (tapCount >= 5) {
            tapCount = 0
            showingAdminDashboard = true
        }
    }

    LaunchedEffect(feedback) {
        val event = feedback ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(event.message)
        newsViewModel.clearFeedback()
    }

    if (showingBookmarks && !showingAdminDashboard) {
        BackHandler { showingBookmarks = false }
    }

    val bookmarkKeys = remember(bookmarks) { bookmarks.map { it.storyKey }.toSet() }
    val currentFeedState = articlesByCategory[selectedCategory] ?: UiState.Loading

    QuickNewsTheme(darkTheme = isDarkTheme) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 720.dp)
                ) {
                    if (showingAdminDashboard) {
                        AdminDashboardScreen(
                            localAnalytics = localAnalytics,
                            bookmarkCount = bookmarks.size,
                            onAdsConfigSaved = { enabled, clientId ->
                                newsViewModel.updateCachedAdsConfig(enabled, clientId)
                            },
                            onClose = { showingAdminDashboard = false }
                        )
                    } else {
                        Column(modifier = Modifier.fillMaxSize()) {
                            QuickNewsMasthead(
                                isDarkTheme = isDarkTheme,
                                bookmarkCount = bookmarks.size,
                                showingBookmarks = showingBookmarks,
                                searchVisible = searchVisible,
                                onSecretLogoTap = onSecretAdminTap,
                                onToggleTheme = newsViewModel::toggleTheme,
                                onToggleBookmarks = { showingBookmarks = !showingBookmarks },
                                onToggleSearch = {
                                    searchVisible = !searchVisible
                                    if (!searchVisible) newsViewModel.updateSearchQuery("")
                                },
                                onRefresh = {
                                    showingBookmarks = false
                                    newsViewModel.refreshCurrentCategory()
                                }
                            )

                            if (showingBookmarks) {
                                BookmarksView(
                                    bookmarks = bookmarks,
                                    onReadArticle = { article ->
                                        newsViewModel.recordStoryRead(article)
                                        activeArticle = article
                                    },
                                    onWhatsAppShare = { article ->
                                        newsViewModel.recordStoryShare(article)
                                        shareToWhatsApp(context, article)
                                    },
                                    onRemoveBookmark = { article ->
                                        newsViewModel.removeBookmark(article.storyKey)
                                    },
                                    onBackToFeed = { showingBookmarks = false },
                                    modifier = Modifier.weight(1f)
                                )
                            } else {
                                NewsFeedScreen(
                                    selectedCategory = selectedCategory,
                                    feedState = currentFeedState,
                                    isRefreshing = isRefreshing,
                                    showingOfflineCache = showingOfflineCache,
                                    searchVisible = searchVisible,
                                    searchQuery = searchQuery,
                                    bookmarkKeys = bookmarkKeys,
                                    showInstallBanner = !installBannerDismissed,
                                    adsEnabled = adsConfig.first,
                                    adsenseClientId = adsConfig.second,
                                    onSelectCategory = { cat ->
                                        showingBookmarks = false
                                        newsViewModel.selectCategory(cat)
                                    },
                                    onSearchQueryChange = newsViewModel::updateSearchQuery,
                                    onRefresh = newsViewModel::refreshCurrentCategory,
                                    onPinApp = {
                                        val msg = requestPinHomeShortcut(context)
                                        newsViewModel.postFeedback(msg)
                                    },
                                    onDismissInstallBanner = newsViewModel::dismissInstallBanner,
                                    onReadArticle = { article ->
                                        newsViewModel.recordStoryRead(article)
                                        activeArticle = article
                                    },
                                    onWhatsAppShare = { article ->
                                        newsViewModel.recordStoryShare(article)
                                        shareToWhatsApp(context, article)
                                    },
                                    onBookmarkToggle = newsViewModel::toggleBookmark,
                                    onOpenCompliance = { page -> activeCompliancePage = page },
                                    onSecretAdminTap = onSecretAdminTap,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                )
                            }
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
                    newsViewModel.recordStoryShare(article)
                    shareToWhatsApp(context, article)
                },
                onBookmarkToggle = { newsViewModel.toggleBookmark(article) },
                onOpenOriginal = { openExternalUrl(context, article.url) }
            )
        }

        activeCompliancePage?.let { page ->
            ComplianceModal(
                page = page,
                onDismiss = { activeCompliancePage = null },
                onContactEmailClick = { email ->
                    sendContactEmail(context, email, "QuickNews IN Feedback")
                }
            )
        }
    }
}
