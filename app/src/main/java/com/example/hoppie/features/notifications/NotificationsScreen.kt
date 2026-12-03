package com.example.hoppie.features.notifications

import android.text.format.DateUtils
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.hoppie.R
import com.example.hoppie.core.theme.HOPPIETheme
import com.example.hoppie.core.theme.HoppieBlue
import com.example.hoppie.core.theme.HoppieFileSize
import com.example.hoppie.core.theme.HoppieLinkBlue
import com.example.hoppie.core.theme.HoppiePurple
import com.example.hoppie.data.local.HoppieNotificationRecord
import com.example.hoppie.data.local.NotificationCategory

private val ScreenBackground = Color(0xFFF6F8FC)
private val UnreadCardFill = Color(0xFFEEF3FD)
private val CardBorder = Color(0xFFDDE6F5)
private val ActiveChipFill = Color(0xFF45429A)
private val CardShape = RoundedCornerShape(18.dp)

@Composable
internal fun NotificationsScreen(
    onBack: () -> Unit,
    viewModel: NotificationsViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    NotificationsScreenContent(
        state = state,
        onBack = onBack,
        onSelectFilter = viewModel::onSelectFilter,
        onMarkRead = viewModel::onMarkRead,
        onMarkAllRead = viewModel::onMarkAllRead,
        onDismiss = viewModel::onDismiss,
        onClearAll = viewModel::onClearAll
    )
}

@Composable
internal fun NotificationsScreenContent(
    state: NotificationsUiState,
    onBack: () -> Unit,
    onSelectFilter: (NotificationFilter) -> Unit,
    onMarkRead: (String) -> Unit,
    onMarkAllRead: () -> Unit,
    onDismiss: (String) -> Unit,
    onClearAll: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ScreenBackground),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.send_back_arrow),
                        contentDescription = "Back",
                        tint = HoppiePurple,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Notifications",
                        color = HoppiePurple,
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (state.unreadCount > 0) {
                            "${state.unreadCount} unread alert${if (state.unreadCount == 1) "" else "s"}"
                        } else {
                            "Transfer & connection activity"
                        },
                        color = HoppieFileSize,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                if (state.items.isNotEmpty()) {
                    TextButton(onClick = if (state.unreadCount > 0) onMarkAllRead else onClearAll) {
                        Text(
                            text = if (state.unreadCount > 0) "Mark read" else "Clear",
                            color = HoppieLinkBlue,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NotificationFilter.entries.forEach { filter ->
                    val selected = filter == state.selectedFilter
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (selected) ActiveChipFill else Color.White, CircleShape)
                            .border(
                                width = 1.dp,
                                color = if (selected) ActiveChipFill else CardBorder,
                                shape = CircleShape
                            )
                            .clickable(role = Role.Tab) { onSelectFilter(filter) }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = filter.label,
                            color = if (selected) Color.White else HoppiePurple,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            if (state.items.isEmpty()) {
                NotificationsEmptyState(modifier = Modifier.padding(top = 24.dp))
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(state.items, key = { it.id }) { record ->
                        NotificationItemCard(
                            record = record,
                            onClick = { onMarkRead(record.id) },
                            onDismiss = { onDismiss(record.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationItemCard(
    record: HoppieNotificationRecord,
    onClick: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val timeLabel = if (record.timestampMillis > 0L) {
        DateUtils.getRelativeTimeSpanString(
            record.timestampMillis,
            System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS
        ).toString()
    } else {
        "Just now"
    }
    val cardColor = if (record.isRead) Color.White else UnreadCardFill
    val badgeBg = notificationBadgeColor(record.category)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 3.dp,
                shape = CardShape,
                ambientColor = Color(0x182E3A59),
                spotColor = Color(0x182E3A59)
            )
            .clip(CardShape)
            .background(cardColor, CardShape)
            .border(1.dp, if (record.isRead) CardBorder else HoppieBlue, CardShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(badgeBg, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(notificationIconRes(record.category)),
                contentDescription = null,
                modifier = Modifier.size(26.dp),
                contentScale = ContentScale.Fit
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = record.title,
                    color = HoppiePurple,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (!record.isRead) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(ActiveChipFill, CircleShape)
                    )
                }
            }
            if (record.message.isNotBlank()) {
                Text(
                    text = record.message,
                    color = HoppieFileSize,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "${record.category.label} · $timeLabel",
                color = HoppieFileSize.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodySmall
            )
        }

        IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
            Icon(
                painter = painterResource(R.drawable.send_remove),
                contentDescription = "Dismiss notification",
                tint = HoppieFileSize.copy(alpha = 0.7f),
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

@Composable
private fun NotificationsEmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White, RoundedCornerShape(20.dp))
            .border(1.dp, CardBorder, RoundedCornerShape(20.dp))
            .padding(horizontal = 24.dp, vertical = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Image(
            painter = painterResource(R.drawable.notification_bell),
            contentDescription = null,
            modifier = Modifier.size(56.dp)
        )
        Text(
            text = "No notifications yet",
            color = HoppiePurple,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center
        )
        Text(
            text = "Transfer completions, declined offers, and connection alerts will appear here.",
            color = HoppieFileSize,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center
        )
    }
}

@DrawableRes
private fun notificationIconRes(category: NotificationCategory): Int = when (category) {
    NotificationCategory.TransferCompleted -> R.drawable.transfer_completed
    NotificationCategory.ConnectionLost,
    NotificationCategory.ConnectionFailed -> R.drawable.wifi_error_icon
    NotificationCategory.Declined,
    NotificationCategory.StoppedSharing,
    NotificationCategory.Info -> R.drawable.info_icon
}

private fun notificationBadgeColor(category: NotificationCategory): Color = when (category) {
    NotificationCategory.TransferCompleted -> Color(0xFFE4F6EC)
    NotificationCategory.Declined -> Color(0xFFFDECEC)
    NotificationCategory.StoppedSharing -> Color(0xFFFFF2E5)
    NotificationCategory.ConnectionLost,
    NotificationCategory.ConnectionFailed -> Color(0xFFFDECEC)
    NotificationCategory.Info -> Color(0xFFEAF2FE)
}

@Preview(showBackground = true)
@Composable
private fun NotificationsScreenPreview() {
    HOPPIETheme {
        NotificationsScreenContent(
            state = NotificationsUiState(
                unreadCount = 2,
                items = listOf(
                    HoppieNotificationRecord(
                        id = "1",
                        category = NotificationCategory.TransferCompleted,
                        title = "Transfer completed",
                        message = "Received 2 files from Athena.",
                        timestampMillis = System.currentTimeMillis() - 60_000L,
                        isRead = false
                    ),
                    HoppieNotificationRecord(
                        id = "2",
                        category = NotificationCategory.Declined,
                        title = "Files declined",
                        message = "Haidie declined the files and stopped sharing.",
                        timestampMillis = System.currentTimeMillis() - 300_000L,
                        isRead = false
                    ),
                    HoppieNotificationRecord(
                        id = "3",
                        category = NotificationCategory.ConnectionFailed,
                        title = "Connection failed",
                        message = "Connection failed. Tap rescan when ready to send again.",
                        timestampMillis = System.currentTimeMillis() - 900_000L,
                        isRead = true
                    )
                )
            ),
            onBack = {},
            onSelectFilter = {},
            onMarkRead = {},
            onMarkAllRead = {},
            onDismiss = {},
            onClearAll = {}
        )
    }
}
