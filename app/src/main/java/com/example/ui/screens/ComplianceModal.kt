package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.CompliancePage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComplianceModal(
    page: CompliancePage,
    onDismiss: () -> Unit,
    onContactEmailClick: (String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val contactEmail = "editor@quicknewsin.in"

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
                .padding(bottom = 28.dp)
                .testTag("compliance_modal_${page.name.lowercase()}")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = page.title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("compliance_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close page"
                    )
                }
            }

            Text(
                text = "Last updated: December 30, 2026  •  QuickNews IN",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(16.dp))

            when (page) {
                CompliancePage.ABOUT -> {
                    ComplianceSection(
                        heading = "Our Mission",
                        body = "QuickNews IN is a fast, mobile-first news aggregator built for readers across India and West Bengal. We curate timely headlines across Top News, West Bengal (WB), Jobs & Careers, National India updates, and Global affairs in a distraction-free dark and light reading experience."
                    )
                    ComplianceSection(
                        heading = "Editorial Standards",
                        body = "We prioritize verified public RSS news feeds and attribute every report directly to its originating publisher with a one-tap link to read the full source article."
                    )
                    ComplianceSection(
                        heading = "Built for Speed",
                        body = "Stories load swiftly, save offline to your device bookmarks, and share effortlessly to WhatsApp in a single tap."
                    )
                }

                CompliancePage.CONTACT -> {
                    ComplianceSection(
                        heading = "Editorial Desk & Feedback",
                        body = "For newsroom corrections, copyright inquiries, content attribution questions, or advertising partnerships, please reach out to our team directly via email."
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "Official Email",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = contactEmail,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = { onContactEmailClick(contactEmail) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("contact_email_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Email,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Email QuickNews IN Desk")
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    ComplianceSection(
                        heading = "Response Window",
                        body = "We typically respond to reader feedback and compliance notices within 2 business days."
                    )
                }

                CompliancePage.PRIVACY -> {
                    ComplianceSection(
                        heading = "Local Storage & Preferences",
                        body = "QuickNews IN stores your saved bookmarks, Dark/Light theme choice, and cached offline headlines directly on your device using Android DataStore. No sign-in is required to read news."
                    )
                    ComplianceSection(
                        heading = "Analytics & Firebase",
                        body = "Aggregate non-personal traffic counts (page views, category interest, and story clicks) may be synced to Cloud Firestore by authorized administrators solely to understand reader demand and improve coverage."
                    )
                    ComplianceSection(
                        heading = "Advertising & Third-Party Partners",
                        body = "Advertising placements remain disabled until approved and configured by the publisher. When active, third-party ad partners (such as Google AdSense on web editions or approved ad SDKs) may use cookies or device identifiers in accordance with applicable privacy laws and user consent."
                    )
                    ComplianceSection(
                        heading = "Contact Privacy Team",
                        body = "To request information or submit a privacy concern, email $contactEmail."
                    )
                }

                CompliancePage.TERMS -> {
                    ComplianceSection(
                        heading = "Acceptance of Terms",
                        body = "By accessing QuickNews IN, you agree to use the app for lawful, personal, non-commercial news reading."
                    )
                    ComplianceSection(
                        heading = "External News Sources",
                        body = "Headlines and summaries link to third-party news organizations. All trademarks, copyrights, and full articles remain the intellectual property of their respective publishers."
                    )
                    ComplianceSection(
                        heading = "Availability & Changes",
                        body = "We may update categories, features, or these terms periodically to improve reliability and comply with platform policies."
                    )
                }

                CompliancePage.DISCLAIMER -> {
                    ComplianceSection(
                        heading = "Information Accuracy",
                        body = "QuickNews IN aggregates headlines and short excerpts from public news feeds for quick reading convenience. While we strive for accuracy, we do not independently author or guarantee third-party news reports."
                    )
                    ComplianceSection(
                        heading = "Job Notifications",
                        body = "Readers browsing the Jobs category should always verify exam dates, eligibility, and application links directly on the official government or employer portal before applying."
                    )
                    ComplianceSection(
                        heading = "No Professional Advice",
                        body = "Content in QuickNews IN is provided for general informational purposes and does not constitute legal, financial, or career advice."
                    )
                }
            }
        }
    }
}

@Composable
private fun ComplianceSection(heading: String, body: String) {
    Column(modifier = Modifier.padding(bottom = 14.dp)) {
        Text(
            text = heading,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
