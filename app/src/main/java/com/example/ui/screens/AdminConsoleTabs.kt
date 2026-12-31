package com.example.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.MonetizationOn
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.model.CompliancePage
import com.example.data.model.DailyAnalyticsDoc
import com.example.data.model.NewsArticle
import com.example.data.model.NewsCategory
import com.example.data.model.SiteConfigDoc
import com.example.data.model.StoryMetricLocal
import com.example.data.model.StoryStatDoc
import com.example.data.model.UiState
import com.example.ui.components.AdSenseSlotBanner
import com.example.ui.components.ArticleRowCard
import com.example.ui.components.CategoryChipStrip
import com.example.ui.theme.AnalyticsMonoFont
import com.example.ui.theme.WhatsAppGreenBright
import com.example.ui.viewmodel.AppUpdateUiState

@Composable
fun AdminOverviewTab(
    cloudDaily: DailyAnalyticsDoc?,
    cloudStories: List<StoryStatDoc>,
    analyticsSourceLabel: String = "Cloud Firestore",
    isSaving: Boolean,
    cloudStatusNotice: String? = null,
    onReconnectCloud: () -> Unit = {},
    onSyncNow: () -> Unit,
    onEditMetricsClick: () -> Unit,
    onOpenNewsroom: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val totalViews = (cloudDaily?.totalViews ?: 0L).coerceAtLeast(0L)
    val todayVisits = (cloudDaily?.todayVisits ?: 0L).coerceAtLeast(0L)
    val categoryViewsMap = mapOf(
        NewsCategory.TOP_NEWS to (cloudDaily?.topNewsViews ?: 0L).coerceAtLeast(0L),
        NewsCategory.WB to (cloudDaily?.wbViews ?: 0L).coerceAtLeast(0L),
        NewsCategory.JOBS to (cloudDaily?.jobsViews ?: 0L).coerceAtLeast(0L),
        NewsCategory.INDIA to (cloudDaily?.indiaViews ?: 0L).coerceAtLeast(0L),
        NewsCategory.GLOBAL to (cloudDaily?.globalViews ?: 0L).coerceAtLeast(0L)
    )

    val mergedTopStories: List<StoryMetricLocal> = remember(cloudStories) {
        val byKey = linkedMapOf<String, StoryMetricLocal>()
        for (c in cloudStories) {
            val resolvedKey = c.storyKey.ifBlank { c.id }.trim()
            if (resolvedKey.isBlank()) continue
            val views = c.views.coerceAtLeast(0L)
            val shares = c.shares.coerceAtLeast(0L)
            if (views <= 0L && shares <= 0L) continue
            byKey[resolvedKey] = StoryMetricLocal(
                storyKey = resolvedKey,
                title = c.title.ifBlank { resolvedKey },
                category = NewsCategory.fromRaw(c.category),
                source = c.source.ifBlank { "QuickNews IN" },
                views = views,
                shares = shares
            )
        }
        byKey.values
            .sortedByDescending { it.views * 10L + it.shares }
            .take(15)
    }

    val totalStoryShares = remember(mergedTopStories) {
        mergedTopStories.sumOf { it.shares }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .testTag("admin_overview_tab"),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onSyncNow,
                        enabled = !isSaving,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("overview_sync_button")
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(if (isSaving) "Syncing…" else "Sync Cloud")
                    }
                    Button(
                        onClick = onEditMetricsClick,
                        enabled = !isSaving,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("overview_edit_metrics_button")
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Update Stats")
                    }
                }
                Text(
                    text = "Read-only • $analyticsSourceLabel • Admin opens never count as views",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .testTag("overview_readonly_source_label")
                )
            }
        }

        if (!cloudStatusNotice.isNullOrBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("overview_cloud_offline_banner")
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = "Cloud diagnostic",
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Firestore Diagnostic",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onReconnectCloud,
                                enabled = !isSaving,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("overview_reconnect_button")
                            ) {
                                Text("Reconnect")
                            }
                        }
                        Text(
                            text = cloudStatusNotice,
                            fontFamily = AnalyticsMonoFont,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AdminKpiTile("Total Views", totalViews.toString(), Icons.Rounded.Visibility, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                AdminKpiTile("Today's Visits", todayVisits.toString(), Icons.Rounded.Today, MaterialTheme.colorScheme.secondary, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AdminKpiTile("Total Shares", totalStoryShares.toString(), Icons.Rounded.Share, WhatsAppGreenBright, Modifier.weight(1f))
                AdminKpiTile("Top Stories", mergedTopStories.size.toString(), Icons.Rounded.TrendingUp, MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Category Breakdown",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(10.dp))
                    val maxViews = (categoryViewsMap.values.maxOrNull() ?: 1L).coerceAtLeast(1L)
                    NewsCategory.entries.forEach { cat ->
                        val count = categoryViewsMap[cat] ?: 0L
                        val pct by animateFloatAsState(
                            targetValue = (count.toFloat() / maxViews.toFloat()).coerceIn(0f, 1f),
                            animationSpec = tween(400),
                            label = "cat_bar_${cat.name}"
                        )
                        Column(modifier = Modifier.padding(vertical = 5.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(cat.displayLabel, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "$count views",
                                    fontFamily = AnalyticsMonoFont,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(pct.coerceAtLeast(if (count > 0) 0.04f else 0f))
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(cat.accentColor)
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Most Read / Top Clicked Stories",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (mergedTopStories.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = "${mergedTopStories.size} tracked",
                            fontFamily = AnalyticsMonoFont,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        if (mergedTopStories.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "No reader views recorded in Cloud Firestore or Realtime Database yet. Admin opens and refreshes never count as views.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = onOpenNewsroom,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("overview_browse_newsroom_button")
                        ) {
                            Text("Browse Newsroom")
                        }
                    }
                }
            }
        } else {
            itemsIndexed(mergedTopStories, key = { _, s -> s.storyKey }) { idx, story ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(story.category.accentColor.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${idx + 1}",
                                fontFamily = AnalyticsMonoFont,
                                fontWeight = FontWeight.Bold,
                                color = story.category.accentColor
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = story.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${story.category.displayLabel} • ${story.source}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "${story.views}v",
                                fontFamily = AnalyticsMonoFont,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${story.shares}s",
                                fontFamily = AnalyticsMonoFont,
                                style = MaterialTheme.typography.labelSmall,
                                color = WhatsAppGreenBright
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AdminNewsroomTab(
    selectedCategory: NewsCategory,
    feedState: UiState<List<NewsArticle>>,
    isRefreshing: Boolean,
    bookmarkKeys: Set<String>,
    onSelectCategory: (NewsCategory) -> Unit,
    onRefresh: () -> Unit,
    onReadArticle: (NewsArticle) -> Unit,
    onShareArticle: (NewsArticle) -> Unit,
    onToggleBookmark: (NewsArticle) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Live Feed Monitor",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.testTag("newsroom_refresh_button")
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh live feeds")
            }
        }

        CategoryChipStrip(
            selectedCategory = selectedCategory,
            onSelectCategory = onSelectCategory
        )

        when (feedState) {
            is UiState.Loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            is UiState.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(feedState.message, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onRefresh, modifier = Modifier.height(48.dp)) {
                        Text("Retry")
                    }
                }
            }

            is UiState.Success -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
                ) {
                    itemsIndexed(feedState.data, key = { _, a -> a.storyKey }) { _, article ->
                        ArticleRowCard(
                            article = article,
                            isBookmarked = article.storyKey in bookmarkKeys,
                            onReadClick = { onReadArticle(article) },
                            onWhatsAppShare = { onShareArticle(article) },
                            onBookmarkToggle = { onToggleBookmark(article) }
                        )
                    }
                    if (isRefreshing) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(22.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AdminAdSenseTab(
    cloudAds: SiteConfigDoc?,
    isSaving: Boolean,
    onSaveAds: (Boolean, String) -> Unit,
    modifier: Modifier = Modifier
) {
    var adsEnabledDraft by remember { mutableStateOf(false) }
    var adsClientDraft by remember { mutableStateOf("") }
    var initialized by remember { mutableStateOf(false) }

    LaunchedEffect(cloudAds) {
        if (cloudAds != null && !initialized) {
            adsEnabledDraft = cloudAds.adsEnabled
            adsClientDraft = cloudAds.adsenseClientId
            initialized = true
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("admin_adsense_tab"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.MonetizationOn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("AdSense Controls", style = MaterialTheme.typography.titleLarge)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Saved directly to Cloud Firestore (/site_config/ads_settings). Keep ads disabled until approval is complete.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "adsEnabled",
                            fontFamily = AnalyticsMonoFont,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = if (adsEnabledDraft) "Enabled (visible in feed)" else "Disabled (cleanly hidden)",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (adsEnabledDraft) WhatsAppGreenBright else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = adsEnabledDraft,
                        onCheckedChange = { adsEnabledDraft = it },
                        modifier = Modifier.testTag("ads_enabled_switch")
                    )
                }

                Spacer(Modifier.height(14.dp))

                OutlinedTextField(
                    value = adsClientDraft,
                    onValueChange = { if (it.length <= 64) adsClientDraft = it },
                    label = { Text("AdSense Client ID") },
                    placeholder = { Text("ca-pub-xxxxxxxxxxxxxxxx") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("adsense_client_id_input")
                )

                Spacer(Modifier.height(16.dp))

                Button(
                    onClick = { onSaveAds(adsEnabledDraft, adsClientDraft) },
                    enabled = !isSaving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("save_ads_config_button")
                ) {
                    Text(if (isSaving) "Saving..." else "Save Ad Settings to Cloud")
                }
            }
        }

        Text(
            text = "Live Placement Preview",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (adsEnabledDraft) {
            AdSenseSlotBanner(adsenseClientId = adsClientDraft)
        } else {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Ad slot is currently hidden. Toggle adsEnabled ON above to preview and activate.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdminAccountTab(
    userEmail: String,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onOpenGoogleSecurity: () -> Unit,
    onOpenGoogleRecovery: () -> Unit,
    onOpenCompliance: (CompliancePage) -> Unit,
    updateUiState: AppUpdateUiState,
    updateSourceUrl: String,
    updateSummary: String,
    onCheckForUpdates: () -> Unit,
    onConfigureUpdateSource: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("admin_account_tab"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(WhatsAppGreenBright.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = WhatsAppGreenBright
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(OWNER_NAME, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Admin ID: $OWNER_ADMIN_ID",
                            fontFamily = AnalyticsMonoFont,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = userEmail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("Password & Recovery", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Access is secured through Google Sign-In rather than a hardcoded APK password or paid SMS/OTP gateway. Manage or recover your password securely via your Google Account.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onOpenGoogleSecurity,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("account_change_password_button")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Change Password (Google Security)")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onOpenGoogleRecovery,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text("Account Recovery Options")
                }
            }
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("Dark Mode", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = if (isDarkTheme) "Obsidian dark theme" else "Light paper theme",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = isDarkTheme,
                    onCheckedChange = { onToggleTheme() },
                    modifier = Modifier.testTag("account_theme_switch")
                )
            }
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("App Updates", style = MaterialTheme.typography.titleMedium)
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            fontFamily = AnalyticsMonoFont,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = updateSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (updateUiState is AppUpdateUiState.Error) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (updateSourceUrl.isBlank()) {
                        "Source: Not configured yet"
                    } else {
                        "Source: $updateSourceUrl"
                    },
                    fontFamily = AnalyticsMonoFont,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val isChecking = updateUiState is AppUpdateUiState.Checking
                    val hasUpdate = updateUiState is AppUpdateUiState.UpdateAvailable ||
                        updateUiState is AppUpdateUiState.ReadyToInstall
                    Button(
                        onClick = onCheckForUpdates,
                        enabled = !isChecking,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("account_check_updates_button")
                    ) {
                        if (isChecking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            when {
                                isChecking -> "Checking…"
                                hasUpdate -> "View Update"
                                else -> "Check for Updates"
                            }
                        )
                    }
                    OutlinedButton(
                        onClick = onConfigureUpdateSource,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("account_configure_update_source_button")
                    ) {
                        Text("Source")
                    }
                }
            }
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Compliance Pages", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    CompliancePage.entries.forEach { page ->
                        TextButton(onClick = { onOpenCompliance(page) }) {
                            Text(page.footerLabel)
                        }
                    }
                }
            }
        }

        Button(
            onClick = onSignOut,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = Color.White
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag("account_sign_out_button")
        ) {
            Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Sign Out")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditDailyMetricsSheet(
    initialTotal: Long,
    initialVisits: Long,
    initialTop: Long,
    initialWb: Long,
    initialJobs: Long,
    initialIndia: Long,
    initialGlobal: Long,
    onDismiss: () -> Unit,
    onSave: (Long, Long, Long, Long, Long, Long, Long) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var total by remember { mutableStateOf(initialTotal.toString()) }
    var visits by remember { mutableStateOf(initialVisits.toString()) }
    var top by remember { mutableStateOf(initialTop.toString()) }
    var wb by remember { mutableStateOf(initialWb.toString()) }
    var jobs by remember { mutableStateOf(initialJobs.toString()) }
    var india by remember { mutableStateOf(initialIndia.toString()) }
    var global by remember { mutableStateOf(initialGlobal.toString()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Update Today's Traffic Metrics", style = MaterialTheme.typography.headlineSmall)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricNumField("Total Views", total, { total = it }, Modifier.weight(1f))
                MetricNumField("Today's Visits", visits, { visits = it }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricNumField("Top News", top, { top = it }, Modifier.weight(1f))
                MetricNumField("WB", wb, { wb = it }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricNumField("Jobs", jobs, { jobs = it }, Modifier.weight(1f))
                MetricNumField("India", india, { india = it }, Modifier.weight(1f))
            }
            MetricNumField("Global", global, { global = it }, Modifier.fillMaxWidth())

            Spacer(Modifier.height(6.dp))
            Button(
                onClick = {
                    onSave(
                        total.toLongOrNull() ?: 0L,
                        visits.toLongOrNull() ?: 0L,
                        top.toLongOrNull() ?: 0L,
                        wb.toLongOrNull() ?: 0L,
                        jobs.toLongOrNull() ?: 0L,
                        india.toLongOrNull() ?: 0L,
                        global.toLongOrNull() ?: 0L
                    )
                    onDismiss()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Text("Save Metrics to Firestore")
            }
        }
    }
}

@Composable
private fun MetricNumField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit).take(12)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier
    )
}

@Composable
private fun AdminKpiTile(
    label: String,
    value: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                Text(
                    label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = value,
                fontFamily = AnalyticsMonoFont,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
