package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.model.CompliancePage
import com.example.data.model.NewsArticle
import com.example.data.model.NewsCategory
import com.example.data.model.UiState
import com.example.ui.components.AdSenseSlotBanner
import com.example.ui.components.ArticleRowCard
import com.example.ui.components.CategoryChipStrip
import com.example.ui.components.ComplianceFooter
import com.example.ui.components.HeroLeadArticleCard
import com.example.ui.components.InstallAppPromptBanner
import com.example.ui.components.SearchFilterBar

@Composable
fun NewsFeedScreen(
    selectedCategory: NewsCategory,
    feedState: UiState<List<NewsArticle>>,
    isRefreshing: Boolean,
    showingOfflineCache: Boolean,
    searchVisible: Boolean,
    searchQuery: String,
    bookmarkKeys: Set<String>,
    showInstallBanner: Boolean,
    adsEnabled: Boolean,
    adsenseClientId: String,
    onSelectCategory: (NewsCategory) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onPinApp: () -> Unit,
    onDismissInstallBanner: () -> Unit,
    onReadArticle: (NewsArticle) -> Unit,
    onWhatsAppShare: (NewsArticle) -> Unit,
    onBookmarkToggle: (NewsArticle) -> Unit,
    onOpenCompliance: (CompliancePage) -> Unit,
    onSecretAdminTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        CategoryChipStrip(
            selectedCategory = selectedCategory,
            onSelectCategory = onSelectCategory
        )

        if (isRefreshing) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary
            )
        }

        AnimatedVisibility(visible = searchVisible) {
            SearchFilterBar(
                query = searchQuery,
                onQueryChange = onSearchQueryChange
            )
        }

        when (feedState) {
            is UiState.Loading -> {
                FeedLoadingSkeleton(category = selectedCategory)
            }

            is UiState.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 32.dp)
                        .testTag("feed_error_state"),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(52.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Couldn't load ${selectedCategory.displayLabel}",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = feedState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = onRefresh,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("retry_feed_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Try Again")
                    }
                    Spacer(Modifier.height(24.dp))
                    ComplianceFooter(
                        onOpenPage = onOpenCompliance,
                        onSecretAdminTap = onSecretAdminTap
                    )
                }
            }

            is UiState.Success -> {
                val filteredArticles = remember(feedState.data, searchQuery) {
                    val q = searchQuery.trim()
                    if (q.isEmpty()) {
                        feedState.data
                    } else {
                        feedState.data.filter {
                            it.title.contains(q, ignoreCase = true) ||
                                it.source.contains(q, ignoreCase = true) ||
                                it.summary.contains(q, ignoreCase = true)
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("news_feed_list"),
                    contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp)
                ) {
                    if (showInstallBanner) {
                        item(key = "install_banner") {
                            InstallAppPromptBanner(
                                onPinApp = onPinApp,
                                onDismiss = onDismissInstallBanner
                            )
                        }
                    }

                    if (showingOfflineCache) {
                        item(key = "offline_banner") {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CloudOff,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Offline mode — showing last synced headlines",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }
                    }

                    if (filteredArticles.isEmpty()) {
                        item(key = "empty_search") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp, horizontal = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "No matching headlines for \"$searchQuery\"",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "Try a shorter keyword or switch categories.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        val lead = filteredArticles.first()
                        item(key = "lead_${lead.storyKey}") {
                            HeroLeadArticleCard(
                                article = lead,
                                isBookmarked = lead.storyKey in bookmarkKeys,
                                onReadClick = { onReadArticle(lead) },
                                onWhatsAppShare = { onWhatsAppShare(lead) },
                                onBookmarkToggle = { onBookmarkToggle(lead) }
                            )
                        }

                        if (adsEnabled) {
                            item(key = "ad_slot_top") {
                                AdSenseSlotBanner(adsenseClientId = adsenseClientId)
                            }
                        }

                        item(key = "section_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Latest in ${selectedCategory.displayLabel}",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${filteredArticles.size} stories",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        val remaining = filteredArticles.drop(1)
                        itemsIndexed(
                            items = remaining,
                            key = { _, item -> item.storyKey }
                        ) { index, article ->
                            ArticleRowCard(
                                article = article,
                                isBookmarked = article.storyKey in bookmarkKeys,
                                onReadClick = { onReadArticle(article) },
                                onWhatsAppShare = { onWhatsAppShare(article) },
                                onBookmarkToggle = { onBookmarkToggle(article) }
                            )
                            if (adsEnabled && index == 3) {
                                AdSenseSlotBanner(adsenseClientId = adsenseClientId)
                            }
                        }
                    }

                    item(key = "compliance_footer") {
                        ComplianceFooter(
                            onOpenPage = onOpenCompliance,
                            onSecretAdminTap = onSecretAdminTap
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedLoadingSkeleton(category: NewsCategory) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 16.dp)
            .testTag("feed_loading_state"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = category.accentColor
            )
            Text(
                text = "Fetching live ${category.displayLabel} headlines...",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
        repeat(4) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
            )
        }
    }
}
